/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io;

import org.apache.tika.config.loader.TikaLoader;
import org.apache.tika.detect.Detector;
import org.apache.tika.exception.TikaConfigException;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.mime.MediaType;
import org.apache.tika.parser.ParseContext;
import org.citydb.core.file.InputFile;
import org.citydb.core.file.input.GZipInputFile;
import org.citydb.core.file.input.RegularInputFile;
import org.citydb.core.file.input.ZipInputFile;
import org.citydb.io.util.MediaTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

public class InputFiles {
    private static final Logger logger = LoggerFactory.getLogger(InputFiles.class);
    private static final Pattern PATH_ELEMENT_PATTERN = Pattern.compile("[^*?{}!\\[\\]]+");
    private final Collection<String> pathsOrGlobPatterns;
    private final Detector detector;
    private final Set<String> extensions = new HashSet<>();
    private final Set<MediaType> mediaTypes = new HashSet<>();
    private Path baseDirectory = Path.of(".").toAbsolutePath().normalize();
    private Predicate<Path> filter;

    private InputFiles(Collection<String> pathsOrGlobPatterns) throws IOException {
        this.pathsOrGlobPatterns = pathsOrGlobPatterns;
        try {
            detector = TikaLoader.loadDefault(Thread.currentThread().getContextClassLoader()).loadDetectors();
        } catch (TikaConfigException e) {
            throw new IOException("Failed to initialize media type detection.", e);
        }
    }

    public static InputFiles of(Collection<String> pathsOrGlobPatterns) throws IOException {
        Objects.requireNonNull(pathsOrGlobPatterns, "The list of paths or glob patterns must not be null.");
        return new InputFiles(pathsOrGlobPatterns);
    }

    public static InputFiles of(String... pathsOrGlobPatterns) throws IOException {
        Objects.requireNonNull(pathsOrGlobPatterns, "The list of paths or glob patterns must not be null.");
        return new InputFiles(Arrays.asList(pathsOrGlobPatterns));
    }

    public InputFiles withFileExtension(String extension) {
        if (extension != null) {
            extensions.add(processFileExtension(extension));
        }

        return this;
    }

    public InputFiles withFileExtensions(Collection<String> extensions) {
        if (extensions != null) {
            extensions.forEach(this::withFileExtension);
        }

        return this;
    }

    public InputFiles withMediaType(MediaType mediaType) {
        if (mediaType != null) {
            mediaTypes.add(mediaType);
        }

        return this;
    }

    public InputFiles withMediaTypes(Collection<MediaType> mediaTypes) {
        if (mediaTypes != null) {
            mediaTypes.forEach(this::withMediaType);
        }

        return this;
    }

    public InputFiles withBaseDirectory(Path baseDirectory) {
        if (baseDirectory != null) {
            this.baseDirectory = baseDirectory;
        }

        return this;
    }

    public InputFiles withFilter(Predicate<Path> filter) {
        this.filter = filter;
        return this;
    }

    public List<InputFile> find() throws IOException {
        List<InputFile> inputFiles = new ArrayList<>();
        Set<Path> usedFiles = new HashSet<>();
        String defaultPattern = !extensions.isEmpty()
                ? "regex:(?i).*\\.((" + String.join(")|(", extensions) + ")|(zip)|(gz)|(gzip))$"
                : "regex:.*";

        for (String pathOrGlobPattern : pathsOrGlobPatterns) {
            int first = inputFiles.size();
            LinkedList<String> elements = parse(pathOrGlobPattern);
            Path path = Paths.get(elements.pop());

            if (elements.isEmpty() && Files.isRegularFile(path)) {
                detect(path, inputFiles, usedFiles, defaultPattern, true);
            } else {
                // construct a pattern from the path and the truncated elements
                String pattern = !elements.isEmpty()
                        ? ("glob:" + path.toAbsolutePath().normalize() + File.separator +
                        String.join(File.separator, elements)).replace("\\", "\\\\")
                        : defaultPattern;

                // find files matching the pattern
                PathMatcher matcher = FileSystems.getDefault().getPathMatcher(pattern);
                Files.walkFileTree(path, EnumSet.of(FileVisitOption.FOLLOW_LINKS), Integer.MAX_VALUE,
                        new SimpleFileVisitor<>() {
                            @Override
                            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                                if (attrs.isRegularFile()
                                        && matcher.matches(file.toAbsolutePath().normalize())
                                        && (filter == null || filter.test(file))) {
                                    if (Files.isReadable(file)) {
                                        detect(file, inputFiles, usedFiles, defaultPattern, false);
                                    } else {
                                        logger.warn("Skipping {} (not readable).", file);
                                    }
                                }

                                return FileVisitResult.CONTINUE;
                            }

                            @Override
                            public FileVisitResult visitFileFailed(Path file, IOException e) throws IOException {
                                if (file.equals(path)) {
                                    throw e;
                                }

                                logger.warn("Skipping {} ({}).", file, e.getClass().getName());
                                return FileVisitResult.CONTINUE;
                            }
                        });
            }

            // the order of the file system is not defined
            inputFiles.subList(first, inputFiles.size()).sort(Comparator.comparing(InputFile::getContentFile));
        }

        return inputFiles;
    }

    private LinkedList<String> parse(String file) {
        Matcher matcher = PATH_ELEMENT_PATTERN.matcher("");
        LinkedList<String> elements = new LinkedList<>();
        Path path = null;

        if (file.startsWith("~" + File.separator)) {
            file = System.getProperty("user.home") + file.substring(1);
        }

        do {
            if (matcher.reset(file).matches()) {
                try {
                    path = Paths.get(file);
                } catch (Exception e) {
                    //
                }
            }

            if (path == null) {
                // the file is not a valid path, possibly because of glob patterns.
                // so, let's iteratively truncate the last path element and try again.
                int index = file.lastIndexOf(File.separator);
                String pathElement = file.substring(index + 1);
                file = file.substring(0, index != -1 ? index : 0);

                // remember the truncated element
                elements.addFirst(pathElement);
            }
        } while (path == null && !file.isEmpty());

        // resolve path against the base directory
        path = path == null
                ? baseDirectory
                : baseDirectory.resolve(path);

        elements.addFirst(path.toAbsolutePath().toString());
        return elements;
    }

    private void detect(Path file, List<InputFile> inputFiles, Set<Path> usedFiles, String pattern, boolean force) {
        Path key = file.toAbsolutePath().normalize();
        if (usedFiles.contains(key)) {
            logger.info("Using input file {} only once although it was found multiple times.", key);
            return;
        }

        int size = inputFiles.size();
        MediaType mediaType = getMediaType(file);
        if (mediaType.equals(MediaType.APPLICATION_ZIP)) {
            processZip(file, inputFiles, pattern);
        } else if (mediaType.equals(MediaType.application("gzip"))) {
            processGzip(file, inputFiles);
        } else if (force || isSupportedMediaType(mediaType)) {
            inputFiles.add(new RegularInputFile(file, mediaType));
        }

        // a file skipped by a glob pattern can still be given explicitly
        if (inputFiles.size() > size) {
            usedFiles.add(key);
        }
    }

    private void processZip(Path file, List<InputFile> inputFiles, String pattern) {
        URI uri = URI.create("jar:" + file.toAbsolutePath().toUri());
        try (FileSystem fileSystem = FileSystems.newFileSystem(uri, Collections.emptyMap())) {
            PathMatcher matcher = fileSystem.getPathMatcher(pattern);
            Files.walkFileTree(fileSystem.getPath("/"), new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path contentFile, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile()
                            && matcher.matches(contentFile.toAbsolutePath().normalize())
                            && (filter == null || filter.test(contentFile))) {
                        MediaType mediaType = getMediaType(contentFile);
                        if (isSupportedMediaType(mediaType)) {
                            inputFiles.add(new ZipInputFile(contentFile.toString(), file, uri, mediaType));
                        }
                    }

                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to open ZIP file " + file + ".", e);
        }
    }

    private void processGzip(Path file, List<InputFile> inputFiles) {
        try (InputStream input = new GZIPInputStream(Files.newInputStream(file))) {
            String fileName = file.getFileName().toString().replaceAll("\\.gz(ip)?$", "");
            MediaType mediaType = getMediaType(input, fileName);
            if (isSupportedMediaType(mediaType)) {
                inputFiles.add(new GZipInputFile(file, mediaType));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to open GZIP file " + file + ".", e);
        }
    }

    private boolean isSupportedMediaType(MediaType mediaType) {
        return mediaTypes.isEmpty()
                || mediaTypes.stream().anyMatch(candidate -> MediaTypes.isEqualOrSubMediaType(candidate, mediaType));
    }

    private MediaType getMediaType(Path file) {
        try {
            return getMediaType(TikaInputStream.get(file), file.getFileName().toString());
        } catch (IOException e) {
            return MediaType.EMPTY;
        }
    }

    private MediaType getMediaType(InputStream input, String fileName) {
        return getMediaType(TikaInputStream.get(input), fileName);
    }

    private MediaType getMediaType(TikaInputStream input, String fileName) {
        try {
            Metadata metadata = new Metadata();
            metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, fileName);
            return detector.detect(input, metadata, new ParseContext());
        } catch (IOException e) {
            return MediaType.EMPTY;
        }
    }

    private String processFileExtension(String extension) {
        if (extension.startsWith(".")) {
            extension = extension.substring(1);
        }

        return extension.toLowerCase(Locale.ROOT);
    }
}
