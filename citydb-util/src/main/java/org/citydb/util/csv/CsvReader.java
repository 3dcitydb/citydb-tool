/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.csv;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.stream.IntStream;

public class CsvReader implements AutoCloseable {
    private static final char BYTE_ORDER_MARK = '\uFEFF';

    private final CSVParser parser;
    private final CsvOptions options;
    private final Iterator<CSVRecord> iterator;
    private Row current;
    private Row next;

    public record Row(List<String> values, long lineNumber, long recordNumber) {
        public int size() {
            return values.size();
        }

        public String get(int index) {
            return values.get(index);
        }
    }

    private CsvReader(CSVParser parser, CsvOptions options) {
        this.parser = parser;
        this.options = options;
        iterator = parser.iterator();
    }

    public static CsvReader of(Path file, CsvOptions options) throws CsvException, IOException {
        Objects.requireNonNull(file, "The input file must not be null.");
        Objects.requireNonNull(options, "The CSV options must not be null.");
        CSVParser parser = createParser(file, options);
        try {
            return new CsvReader(parser, options);
        } catch (Throwable e) {
            parser.close();
            throw e;
        }
    }

    private static CSVParser createParser(Path file, CsvOptions options) throws CsvException, IOException {
        CSVFormat format;
        try {
            format = options.toCSVFormat();
        } catch (IllegalArgumentException e) {
            throw new CsvException("Invalid CSV settings.", e);
        }

        Charset charset;
        try {
            charset = Charset.forName(options.getEncoding());
        } catch (IllegalArgumentException e) {
            throw new CsvException("The encoding '" + options.getEncoding() + "' is not supported.", e);
        }

        BufferedReader reader = null;
        try {
            reader = Files.newBufferedReader(file, charset);
            reader.mark(1);
            if (reader.read() != BYTE_ORDER_MARK) {
                reader.reset();
            }

            return format.parse(reader);
        } catch (Throwable e) {
            if (reader != null) {
                reader.close();
            }

            if (e instanceof NoSuchFileException) {
                throw new CsvException("The file " + file + " does not exist.", e);
            } else if (e instanceof CharacterCodingException) {
                throw new CsvException("The file is not encoded in " + options.getEncoding() + ".", e);
            }

            throw e;
        }
    }

    public CsvOptions getOptions() {
        return options;
    }

    public List<String> getHeader() {
        return parser.getHeaderNames();
    }

    public int getColumnIndex(String name) throws CsvException {
        Objects.requireNonNull(name, "The column name must not be null.");
        if (!options.hasHeader()) {
            throw new CsvException("The column name '" + name + "' cannot be used without a header line.");
        } else if (name.isBlank()) {
            throw new CsvException("The column name must not be blank.");
        }

        List<String> header = getHeader();
        return IntStream.range(0, header.size())
                .filter(i -> name.strip().equalsIgnoreCase(header.get(i).strip()))
                .findFirst()
                .orElseThrow(() -> new CsvException("The column name '" + name + "' is not contained " +
                        "in header '" + String.join(",", header) + "'."));
    }

    public long getCurrentLineNumber() {
        return current != null ? current.lineNumber() : 0;
    }

    public long getCurrentRecordNumber() {
        return current != null ? current.recordNumber() : 0;
    }

    public boolean hasNext() throws CsvException {
        if (next == null) {
            next = readNext();
        }

        return next != null;
    }

    public Row next() throws CsvException {
        if (!hasNext()) {
            throw new NoSuchElementException("No more rows available.");
        }

        current = next;
        next = null;
        return current;
    }

    private Row readNext() throws CsvException {
        try {
            while (iterator.hasNext()) {
                CSVRecord record = iterator.next();
                if (record.size() == 1 && record.get(0).isBlank()) {
                    continue;
                }

                return new Row(Collections.unmodifiableList(Arrays.asList(record.values())), parser.getCurrentLineNumber(), record.getRecordNumber());
            }

            return null;
        } catch (UncheckedIOException e) {
            if (e.getCause() instanceof CharacterCodingException) {
                throw new CsvException("The file is not encoded in " + options.getEncoding() + ".", e.getCause());
            }

            throw new CsvException("Failed to read the file at line " + parser.getCurrentLineNumber() + ".",
                    e.getCause());
        }
    }

    @Override
    public void close() throws IOException {
        parser.close();
    }
}
