/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml;

import org.citydb.core.file.InputFile;
import org.citydb.core.file.OutputFile;
import org.citydb.io.FileFormat;
import org.citydb.io.IOAdapter;
import org.citydb.io.IOAdapterException;
import org.citydb.io.citygml.reader.CityJSONReader;
import org.citydb.io.citygml.writer.CityJSONWriter;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadException;
import org.citydb.io.reader.ReadOptions;
import org.citydb.io.validator.ValidateException;
import org.citydb.io.validator.Validator;
import org.citydb.io.writer.FeatureWriter;
import org.citydb.io.writer.WriteException;
import org.citydb.io.writer.WriteOptions;

import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

@FileFormat(name = "CityJSON",
        mediaType = "application/city+json",
        fileExtensions = {".json", ".jsonl", ".cityjson"})
public class CityJSONAdapter implements IOAdapter {
    private CityGMLAdapterContext context;

    @Override
    public void initialize(ClassLoader loader) throws IOAdapterException {
        context = new CityGMLAdapterContext(loader);
    }

    @Override
    public boolean canRead(InputFile file) {
        try (InputStream stream = file.openStream()) {
            byte[] buffer = new byte[1024];
            if (stream.read(buffer) > 0) {
                return Stream.of(new String(buffer, StandardCharsets.UTF_8),
                                new String(buffer, StandardCharsets.UTF_16BE),
                                new String(buffer, StandardCharsets.UTF_16LE),
                                new String(buffer, Charset.forName("UTF-32BE")),
                                new String(buffer, Charset.forName("UTF-32LE")),
                                new String(buffer))
                        .anyMatch(v -> v.contains("CityJSON"));
            }
        } catch (Exception e) {
            //
        }

        return false;
    }

    @Override
    public FeatureReader createReader(InputFile file, ReadOptions options) throws ReadException {
        return new CityJSONReader(file, options, context);
    }

    @Override
    public FeatureWriter createWriter(OutputFile file, WriteOptions options) throws WriteException {
        return new CityJSONWriter(file, options, context);
    }

    @Override
    public Validator createValidator() throws ValidateException {
        return null;
    }
}
