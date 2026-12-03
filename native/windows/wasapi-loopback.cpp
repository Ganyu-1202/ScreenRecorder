#define _WIN32_WINNT 0x0A00
#include <windows.h>
#include <mmdeviceapi.h>
#include <audioclient.h>
#include <functiondiscoverykeys_devpkey.h>
#include <tlhelp32.h>
#include <winternl.h>
#include <stdio.h>
#include <string>
#include <vector>
#include <thread>
#include <atomic>
#include <algorithm>
#include <stdint.h>
static void check(HRESULT hr) { if(FAILED(hr)) { fprintf(stderr,"WASAPI error 0x%08lx\n",(unsigned long)hr); ExitProcess(2); } }
static std::string utf8(const wchar_t* v) { int n=WideCharToMultiByte(CP_UTF8,0,v,-1,0,0,0,0); std::string s(n,0); WideCharToMultiByte(CP_UTF8,0,v,-1,s.data(),n,0,0); s.pop_back(); return s; }
static bool writeAll(HANDLE h,const void* data,DWORD size) { const BYTE* p=(const BYTE*)data; while(size) { DWORD n; if(!WriteFile(h,p,size,&n,0)||!n)return false; p+=n;size-=n; } return true; }
static std::atomic<int> state(0);

static bool supportsProcessLoopback() {
 using GetVersion = LONG (WINAPI*)(PRTL_OSVERSIONINFOW);
 auto version = reinterpret_cast<GetVersion>(GetProcAddress(GetModuleHandleW(L"ntdll.dll"), "RtlGetVersion"));
 RTL_OSVERSIONINFOW info = {};
 info.dwOSVersionInfoSize = sizeof(info);
 return version && version(&info) == 0 && info.dwBuildNumber >= 20348;
}

static uint64_t processCreationTime(HANDLE process) {
 FILETIME created, exited, kernel, user;
 if (!GetProcessTimes(process, &created, &exited, &kernel, &user)) return 0;
 return (uint64_t(created.dwHighDateTime) << 32) | created.dwLowDateTime;
}

static int listProcesses() {
 if (!supportsProcessLoopback()) return 1;
 DWORD session;
 if (!ProcessIdToSessionId(GetCurrentProcessId(), &session)) return 2;
 HANDLE snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
 if (snapshot == INVALID_HANDLE_VALUE) return 2;
 PROCESSENTRY32W entry = {};
 entry.dwSize = sizeof(entry);
 if (Process32FirstW(snapshot, &entry)) {
  do {
   DWORD pid = entry.th32ProcessID, targetSession;
   if (pid == GetCurrentProcessId() || !ProcessIdToSessionId(pid, &targetSession) || targetSession != session) continue;
   HANDLE process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
   if (!process) continue;
   uint64_t created = processCreationTime(process);
   CloseHandle(process);
   if (created) printf("process:%lu:%llu\t%s\n", (unsigned long)pid,
                       (unsigned long long)created, utf8(entry.szExeFile).c_str());
  } while (Process32NextW(snapshot, &entry));
 }
 CloseHandle(snapshot);
 return 0;
}

class ActivationHandler final : public IActivateAudioInterfaceCompletionHandler {
 std::atomic<ULONG> refs{1};
public:
 HANDLE completed = CreateEventW(nullptr, FALSE, FALSE, nullptr);
 IAudioClient* client = nullptr;
 HRESULT result = E_FAIL;

 ~ActivationHandler() { CloseHandle(completed); }
 HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void** object) override {
  *object = nullptr;
  if (iid != __uuidof(IUnknown) && iid != __uuidof(IActivateAudioInterfaceCompletionHandler)
      && iid != __uuidof(IAgileObject)) return E_NOINTERFACE;
  *object = static_cast<IActivateAudioInterfaceCompletionHandler*>(this);
  AddRef();
  return S_OK;
 }
 ULONG STDMETHODCALLTYPE AddRef() override { return ++refs; }
 ULONG STDMETHODCALLTYPE Release() override {
  ULONG remaining = --refs;
  if (!remaining) delete this;
  return remaining;
 }
 HRESULT STDMETHODCALLTYPE ActivateCompleted(IActivateAudioInterfaceAsyncOperation* operation) override {
  IUnknown* activated = nullptr;
  HRESULT activation;
  result = operation->GetActivateResult(&activation, &activated);
  if (SUCCEEDED(result)) result = activation;
  if (SUCCEEDED(result)) result = activated->QueryInterface(__uuidof(IAudioClient), (void**)&client);
  if (activated) activated->Release();
  SetEvent(completed);
  return S_OK;
 }
};

static IAudioClient* activateProcessLoopback(DWORD pid) {
 // AUDIOCLIENT_ACTIVATION_PARAMS ABI, also usable with older MinGW headers.
 struct {
  DWORD activationType = 1; // AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK
  DWORD targetProcessId;
  DWORD loopbackMode = 0; // PROCESS_LOOPBACK_MODE_INCLUDE_TARGET_PROCESS_TREE
 } params;
 params.targetProcessId = pid;
 PROPVARIANT activation = {};
 activation.vt = VT_BLOB;
 activation.blob.cbSize = sizeof(params);
 activation.blob.pBlobData = reinterpret_cast<BYTE*>(&params);

 auto* handler = new ActivationHandler;
 if (!handler->completed) check(HRESULT_FROM_WIN32(GetLastError()));
 IActivateAudioInterfaceAsyncOperation* operation = nullptr;
 check(ActivateAudioInterfaceAsync(L"VAD\\Process_Loopback", __uuidof(IAudioClient),
                                    &activation, handler, &operation));
 if (WaitForSingleObject(handler->completed, 5000) != WAIT_OBJECT_0) check(E_FAIL);
 check(handler->result);
 IAudioClient* client = handler->client;
 operation->Release();
 handler->Release();
 return client;
}

int wmain(int argc,wchar_t** argv) {
 if (argc == 2 && wcscmp(argv[1], L"--list-processes") == 0) return listProcesses();
 check(CoInitializeEx(NULL,COINIT_MULTITHREADED));
 const bool processLoopback = argc == 3 && wcsncmp(argv[1], L"process:", 8) == 0;
 IMMDeviceEnumerator* en=nullptr;
 if (!processLoopback) check(CoCreateInstance(__uuidof(MMDeviceEnumerator),NULL,CLSCTX_ALL,__uuidof(IMMDeviceEnumerator),(void**)&en));
 if(argc==2 && wcscmp(argv[1],L"--list")==0) {
  IMMDeviceCollection* ds=nullptr; check(en->EnumAudioEndpoints(eRender,DEVICE_STATE_ACTIVE,&ds)); UINT n; check(ds->GetCount(&n));
  for(UINT i=0;i<n;i++) { IMMDevice* d; check(ds->Item(i,&d)); LPWSTR id; check(d->GetId(&id)); IPropertyStore* p; check(d->OpenPropertyStore(STGM_READ,&p)); PROPVARIANT v; PropVariantInit(&v); check(p->GetValue(PKEY_Device_FriendlyName,&v));
   printf("%s\t%s\n",utf8(id).c_str(),v.vt==VT_LPWSTR?utf8(v.pwszVal).c_str():"Playback device");
   PropVariantClear(&v);p->Release();CoTaskMemFree(id);d->Release(); }
  ds->Release();en->Release();CoUninitialize();return 0;
 }
 if(argc!=3) return 1;
 IMMDevice* device = nullptr;
 IAudioClient* client = nullptr;
 IAudioClient* render = nullptr;
 IAudioRenderClient* output = nullptr;
 HANDLE target = nullptr;
 HANDLE packetReady = nullptr;
 WAVEFORMATEX processFormat = {WAVE_FORMAT_PCM, 2, 44100, 176400, 4, 16, 0};
 WAVEFORMATEX* mix = &processFormat;
 UINT capacity = 0;
 BYTE* silence;
 if (processLoopback) {
  if (!supportsProcessLoopback()) return 1;
  wchar_t* separator;
  unsigned long pid = wcstoul(argv[1] + 8, &separator, 10);
  if (!pid || *separator != L':') return 1;
  wchar_t* end;
  uint64_t created = wcstoull(separator + 1, &end, 10);
  if (!created || *end) return 1;
  target = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION | SYNCHRONIZE, FALSE, pid);
  if (!target || processCreationTime(target) != created || WaitForSingleObject(target, 0) != WAIT_TIMEOUT) {
   fputs("Selected audio process is no longer running or accessible\n", stderr);
   return 2;
  }
  client = activateProcessLoopback(pid);
  check(client->Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK |
                           AUDCLNT_STREAMFLAGS_EVENTCALLBACK | AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM,
                           0, 0, mix, nullptr));
  packetReady = CreateEventW(nullptr, FALSE, FALSE, nullptr);
  if (!packetReady) check(HRESULT_FROM_WIN32(GetLastError()));
  check(client->SetEventHandle(packetReady));
 } else {
  check(en->GetDevice(argv[1], &device));
  check(device->Activate(__uuidof(IAudioClient), CLSCTX_ALL, nullptr, (void**)&client));
  check(client->GetMixFormat(&mix));
  // Keep the endpoint engine running during silence so the capture clock never stalls.
  check(device->Activate(__uuidof(IAudioClient), CLSCTX_ALL, nullptr, (void**)&render));
  check(render->Initialize(AUDCLNT_SHAREMODE_SHARED, 0, 1000000, 0, mix, nullptr));
  check(render->GetService(__uuidof(IAudioRenderClient), (void**)&output));
  check(render->GetBufferSize(&capacity));
  check(output->GetBuffer(capacity, &silence));
  check(output->ReleaseBuffer(capacity, AUDCLNT_BUFFERFLAGS_SILENT));
  check(client->Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK, 1000000, 0, mix, nullptr));
 }
 IAudioCaptureClient* capture=nullptr;check(client->GetService(__uuidof(IAudioCaptureClient),(void**)&capture));
 HANDLE pipe=CreateNamedPipeW(argv[2],PIPE_ACCESS_OUTBOUND,PIPE_TYPE_BYTE|PIPE_WAIT|PIPE_REJECT_REMOTE_CLIENTS,1,8192,8192,0,NULL);
 if(pipe==INVALID_HANDLE_VALUE)return 3;
 puts("READY");fflush(stdout);
 std::thread([] { int c;while((c=getchar())!=EOF) { if(c=='p')state=1; if(c=='r')state=0; if(c=='q')ExitProcess(0); } ExitProcess(0); }).detach();
 if(!ConnectNamedPipe(pipe,NULL)&&GetLastError()!=ERROR_PIPE_CONNECTED)return 4;
 // A streaming WAVE header preserves the endpoint's native sample rate/channels/format.
 DWORD fmtSize=sizeof(WAVEFORMATEX)+mix->cbSize, riffSize=0xffffffff, dataSize=0xffffffff;
 if(!writeAll(pipe,"RIFF",4)||!writeAll(pipe,&riffSize,4)||!writeAll(pipe,"WAVEfmt ",8)||!writeAll(pipe,&fmtSize,4)||!writeAll(pipe,mix,fmtSize)||!writeAll(pipe,"data",4)||!writeAll(pipe,&dataSize,4))return 5;
 if (render) check(render->Start());
 check(client->Start());bool running=true;
 while(running) {
  if (render) {
   UINT padding;check(render->GetCurrentPadding(&padding)); if(padding<capacity) { check(output->GetBuffer(capacity-padding,&silence));check(output->ReleaseBuffer(capacity-padding,AUDCLNT_BUFFERFLAGS_SILENT)); }
  } else if (WaitForSingleObject(packetReady, 100) == WAIT_FAILED) {
   check(HRESULT_FROM_WIN32(GetLastError()));
  }
  UINT packets;check(capture->GetNextPacketSize(&packets));
  while(packets) { BYTE* data;UINT frames;DWORD flags;check(capture->GetBuffer(&data,&frames,&flags,NULL,NULL));
   if(!state.load()) { DWORD bytes=frames*mix->nBlockAlign; std::vector<BYTE> zeros; if(flags&AUDCLNT_BUFFERFLAGS_SILENT) { zeros.resize(bytes);data=zeros.data(); } running=writeAll(pipe,data,bytes); }
   check(capture->ReleaseBuffer(frames));if(!running)break;check(capture->GetNextPacketSize(&packets));
  }
  if (render) Sleep(5);
 }
 client->Stop();CloseHandle(pipe);capture->Release();client->Release();
 if (render) {
  render->Stop();output->Release();render->Release();CoTaskMemFree(mix);device->Release();en->Release();
 } else {
  CloseHandle(packetReady);
  CloseHandle(target);
 }
 CoUninitialize();return 0;
}
