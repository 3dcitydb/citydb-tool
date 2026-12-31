/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io;

import org.apache.tika.mime.MediaType;
import org.citydb.core.file.InputFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InputFilesTest {
    @TempDir
    Path directory;

    @Test
    void sortsTheFilesOfEachArgument() throws Exception {
        for (String name : List.of("data/c.json", "data/b/x.json", "data/b.json", "data/a.json", "data/D.json")) {
            Path file = directory.resolve(name);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "{}");
        }

        assertEquals(List.of("D.json", "a.json", "b.json", "x.json", "c.json"), find("data"));
        assertEquals(List.of("D.json", "a.json", "b.json", "c.json"), find("data" + File.separator + "*.json"));

        // the order of the arguments is kept
        assertEquals(List.of("c.json", "a.json", "x.json"), find("data/c.json", "data/a.json", "data/b"));
    }

    @Test
    void sortsTheEntriesOfAZipFile() throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(directory.resolve("data.zip")))) {
            for (String name : List.of("b.json", "c.json", "a.json")) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("{}".getBytes());
                zip.closeEntry();
            }
        }

        assertEquals(List.of("a.json", "b.json", "c.json"), find("data.zip"));
    }

    @Test
    void usesRepeatedFilesOnlyOnce() throws Exception {
        for (String name : List.of("a.json", "b.json")) {
            Files.writeString(directory.resolve(name), "{}");
        }

        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(directory.resolve("data.zip")))) {
            for (String name : List.of("a.json", "c.json")) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("{}".getBytes());
                zip.closeEntry();
            }
        }

        assertEquals(List.of("b.json", "a.json"), find("b.json", "*.json", "./a.json"));
        assertEquals(List.of("a.json", "c.json", "a.json", "b.json"), find("data.zip", "data.zip", "*.json"));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void ignoresTheCaseOfRepeatedFiles() throws Exception {
        Files.writeString(directory.resolve("b.json"), "{}");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(directory.resolve("data.zip")))) {
            zip.putNextEntry(new ZipEntry("a.json"));
            zip.closeEntry();
        }

        assertEquals(List.of("b.json", "a.json"), find("b.json", "B.json", "data.zip", "DATA.zip"));
    }

    @Test
    void usesFilesSkippedByAGlobPatternIfGivenExplicitly() throws Exception {
        Files.writeString(directory.resolve("a.txt"), "text");
        InputFiles inputFiles = InputFiles.of("*.txt", "a.txt", "a.txt")
                .withMediaType(MediaType.APPLICATION_XML)
                .withBaseDirectory(directory);

        assertEquals(1, inputFiles.find().size());
    }

    private List<String> find(String... files) throws IOException {
        List<String> names = new ArrayList<>();
        for (InputFile file : InputFiles.of(files)
                .withFileExtension("json")
                .withBaseDirectory(directory)
                .find()) {
            names.add(Path.of(file.getContentFile()).getFileName().toString());
            file.openStream().close();
            file.close();
        }

        return names;
    }
}
