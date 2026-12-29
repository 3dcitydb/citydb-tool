/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml;

import org.apache.tika.mime.MediaType;
import org.citydb.core.file.InputFile;
import org.citydb.io.FileFormat;
import org.citydb.io.InputFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CityJSONAdapterTest {
    @TempDir
    private Path tempDir;

    @Test
    void findsAllFileExtensions() throws Exception {
        String content = "{\"type\":\"CityJSON\",\"version\":\"2.0\",\"CityObjects\":{},\"vertices\":[]}";
        for (String name : List.of("a.json", "b.jsonl", "c.cityjson", "d.txt")) {
            Files.writeString(tempDir.resolve(name), content);
        }

        try (OutputStream stream = new GZIPOutputStream(Files.newOutputStream(tempDir.resolve("e.jsonl.gz")))) {
            stream.write(content.getBytes(StandardCharsets.UTF_8));
        }

        FileFormat fileFormat = CityJSONAdapter.class.getAnnotation(FileFormat.class);
        List<String> names = new ArrayList<>();
        for (InputFile file : InputFiles.of(tempDir.toString())
                .withFileExtensions(List.of(fileFormat.fileExtensions()))
                .withMediaType(MediaType.parse(fileFormat.mediaType()))
                .find()) {
            names.add(file.getFile().getFileName().toString());
            file.close();
        }

        assertEquals(List.of("a.json", "b.jsonl", "c.cityjson", "e.jsonl.gz"), names);
    }
}
