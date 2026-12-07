package org.firefly.screenrec.core.recorder;

import org.firefly.screenrec.util.ProcessRunner;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Holds completed segments until the final recording has been published. */
final class RecordingSegments {
    static final int SEGMENT_SECONDS = 20 * 60;

    private final Path directory;
    private final OutputFormat format;
    private final OutputFormat segmentFormat;
    private final Path manifest;
    private final Path index;
    private final Pattern entry;

    static boolean isSupported(Path ffmpeg) throws IOException {
        var formats = ProcessRunner.run(List.of(ffmpeg.toString(), "-hide_banner", "-formats"), 5000);
        if (!formats.ok()) return false;
        List<String> lines = formats.stdout().lines().toList();
        return lines.stream().anyMatch(line -> line.matches("\\s*\\.?E\\s+segment\\s+.*"))
                && lines.stream().anyMatch(line -> line.matches("\\s*D\\.?\\s+concat\\s+.*"));
    }

    RecordingSegments(Path output, OutputFormat format) throws IOException {
        directory = Files.createTempDirectory(output.toAbsolutePath().getParent(), ".screenrec-segments-");
        this.format = format;
        // MP4 edit lists retain the audio lead-in at each boundary in the capture timeline.
        segmentFormat = format == OutputFormat.MKV ? OutputFormat.MP4 : format;
        manifest = directory.resolve("segments.ffconcat");
        index = directory.resolve("segments.csv");
        entry = Pattern.compile("(part-[0-9]{6,}\\." + segmentFormat.extension()
                + "),([0-9]+\\.[0-9]+),[0-9]+\\.[0-9]+");
    }

    Path directory() {
        return directory;
    }

    void addOutput(List<String> command, int seconds) {
        String pattern = directory.toString().replace("%", "%%") + "/part-%06d." + segmentFormat.extension();
        command.addAll(List.of("-f", "segment", "-segment_format", segmentFormat.ffmpegMuxer(),
                "-segment_time", Integer.toString(seconds), "-avoid_negative_ts", "disabled",
                "-reset_timestamps", "1",
                "-segment_list_type", "csv", "-segment_list", index.toString()));
        if (format == OutputFormat.MKV) {
            command.addAll(List.of("-segment_format_options", "movflags=+frag_keyframe+delay_moov"));
        }
        command.add(pattern);
    }

    /** Returns true when all source files were finalized and can be removed. */
    boolean publish(Path ffmpeg, Path output, boolean cleanExit) throws IOException {
        var completed = new ArrayList<Path>();
        var starts = new ArrayList<BigDecimal>();
        if (!Files.isRegularFile(index)) throw new IOException("No recording segment index");
        for (String line : Files.readAllLines(index)) {
            var match = entry.matcher(line);
            if (!match.matches()) throw new IOException("Invalid recording segment index entry: " + line);
            Path part = directory.resolve(match.group(1));
            if (!Files.isRegularFile(part) || Files.size(part) == 0) {
                throw new IOException("Missing completed recording segment: " + part);
            }
            completed.add(part);
            starts.add(new BigDecimal(match.group(2)));
        }
        if (completed.isEmpty()) throw new IOException("No completed recording segments");
        // The segment muxer may list its last file even when writing its trailer failed.
        if (!cleanExit && !hasVideo(ffmpeg, completed.getLast())) {
            completed.removeLast();
            starts.removeLast();
            if (completed.isEmpty()) throw new IOException("No readable recording segments");
        }

        boolean complete;
        try (var files = Files.list(directory)) {
            complete = files.filter(path -> path.getFileName().toString().startsWith("part-"))
                    .allMatch(completed::contains);
        }
        if (completed.size() == 1 && complete && segmentFormat == format) {
            Files.move(completed.getFirst(), output);
            return true;
        }

        StringBuilder list = new StringBuilder("ffconcat version 1.0\n");
        for (int i = 0; i < completed.size(); i++) {
            list.append("file ").append(completed.get(i).getFileName()).append('\n');
            if (i + 1 < completed.size()) {
                // Use the capture timeline so audio padding cannot delay the next video segment.
                BigDecimal duration = starts.get(i + 1).subtract(starts.get(i));
                if (duration.signum() <= 0) throw new IOException("Invalid recording segment timeline");
                list.append("duration ").append(duration.toPlainString()).append('\n');
            }
        }
        Files.writeString(manifest, list);
        Path merged = Files.createTempFile(directory, "merged-", "." + format.extension());
        try {
            var result = ProcessRunner.run(List.of(ffmpeg.toString(), "-hide_banner", "-loglevel", "error", "-xerror",
                    "-nostdin", "-y", "-f", "concat", "-safe", "1", "-i", manifest.toString(),
                    "-map", "0", "-c", "copy", "-f", format.ffmpegMuxer(), merged.toString()), Long.MAX_VALUE);
            if (!result.ok() || Files.size(merged) == 0) {
                throw new IOException("FFmpeg segment merge failed (" + result.exitCode() + "): " + result.stderr());
            }
            Files.move(merged, output);
        } finally {
            Files.deleteIfExists(merged);
        }
        return complete;
    }

    private static boolean hasVideo(Path ffmpeg, Path path) throws IOException {
        return ProcessRunner.run(List.of(ffmpeg.toString(), "-v", "error", "-nostdin",
                "-i", path.toString(), "-map", "0:v:0", "-frames:v", "1", "-c", "copy",
                "-abort_on", "empty_output", "-f", "null", "-"), 10_000).ok();
    }

    void delete() throws IOException {
        try (var files = Files.list(directory)) {
            for (Path path : files.toList()) Files.deleteIfExists(path);
        }
        Files.deleteIfExists(directory);
    }
}
