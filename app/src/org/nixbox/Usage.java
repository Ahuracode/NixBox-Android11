package org.nixbox;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;

/** Bytes a folder takes on the disk (allocated blocks are not visible from Java; this is the sum of file sizes, links not followed). */
final class Usage {
    private Usage() { }
    static long size(File dir) {
        if (!dir.exists()) return 0;
        long[] sum = { 0 };
        try {
            Files.walkFileTree(dir.toPath(), new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult visitFile(Path p, BasicFileAttributes a) { if (a.isRegularFile()) sum[0] += a.size(); return FileVisitResult.CONTINUE; }
                @Override public FileVisitResult visitFileFailed(Path p, IOException e) { return FileVisitResult.CONTINUE; }
            });
        } catch (IOException ignored) { }
        return sum[0];
    }
}
