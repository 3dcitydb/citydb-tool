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
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.stream.IntStream;

public class IdListReader implements AutoCloseable {
    private static final char BYTE_ORDER_MARK = '\uFEFF';

    private final CSVParser parser;
    private final int columnIndex;
    private final IdListOptions options;
    private final Iterator<CSVRecord> iterator;
    private Entry current;
    private Entry next;

    private record Entry(String id, long lineNumber, long recordNumber) {
    }

    private IdListReader(CSVParser parser, int columnIndex, IdListOptions options) {
        this.parser = parser;
        this.options = options;
        this.columnIndex = columnIndex;
        iterator = parser.iterator();
    }

    public static IdListReader of(Path file, IdListOptions options) throws IdListException, IOException {
        Objects.requireNonNull(file, "The input file must not be null.");
        Objects.requireNonNull(options, "The ID list options must not be null.");

        CSVParser parser = createParser(file, options);
        try {
            return new IdListReader(parser, getColumnIndex(parser, options), options);
        } catch (Throwable e) {
            parser.close();
            throw e;
        }
    }

    static CSVParser createParser(Path file, IdListOptions options) throws IdListException, IOException {
        CSVFormat format;
        try {
            format = options.toCSVFormat();
        } catch (IllegalArgumentException e) {
            throw new IdListException("Invalid CSV settings for the ID file: " + e.getMessage(), e);
        }

        Charset charset;
        try {
            charset = Charset.forName(options.getEncoding());
        } catch (IllegalArgumentException e) {
            throw new IdListException("The encoding '" + options.getEncoding() + "' is not supported.", e);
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
                throw new IdListException("The ID file " + file + " does not exist.", e);
            } else if (e instanceof CharacterCodingException) {
                throw new IdListException("The ID file is not encoded in " + options.getEncoding() + ".", e);
            }

            throw e;
        }
    }

    private static int getColumnIndex(CSVParser parser, IdListOptions options) throws IdListException {
        Integer columnIndex = options.getColumnIndex().orElse(null);
        String columnName = options.getColumnName().orElse(null);
        if (columnIndex == null && columnName == null) {
            throw new IdListException("No column index or name provided.");
        } else if (columnIndex == null) {
            List<String> headerNames = parser.getHeaderNames();
            columnIndex = IntStream.range(0, headerNames.size())
                    .filter(i -> columnName.strip().equalsIgnoreCase(headerNames.get(i).strip()))
                    .findFirst()
                    .orElseThrow(() -> new IdListException("The column name '" + columnName + "' is not contained " +
                            "in header '" + String.join(",", headerNames) + "'."));
        } else if (columnIndex < 0) {
            throw new IdListException("The column index must be a non-negative integer but was " + columnIndex + ".");
        }

        return columnIndex;
    }

    public IdListOptions getOptions() {
        return options;
    }

    public List<String> getHeader() {
        return parser.getHeaderNames();
    }

    public long getCurrentLineNumber() {
        return current != null ? current.lineNumber() : 0;
    }

    public long getCurrentRecordNumber() {
        return current != null ? current.recordNumber() : 0;
    }

    public boolean hasNext() throws IdListException {
        if (next == null) {
            next = readNext();
        }

        return next != null;
    }

    public String nextId() throws IdListException {
        if (!hasNext()) {
            throw new NoSuchElementException("No more IDs available.");
        }

        current = next;
        next = null;
        return current.id();
    }

    public long nextDatabaseId() throws IdListException {
        String id = nextId();
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw new IdListException("The value '" + id + "' in line " + current.lineNumber() + " is not a valid " +
                    "database ID, which must be an integer." + (!options.requiresHeader()
                    ? " If the file has a header line, the ID column must be given by name."
                    : ""), e);
        }
    }

    private Entry readNext() throws IdListException {
        try {
            while (iterator.hasNext()) {
                CSVRecord record = iterator.next();
                long lineNumber = parser.getCurrentLineNumber();
                if (record.size() == 1 && record.get(0).isBlank()) {
                    continue;
                } else if (columnIndex >= record.size()) {
                    throw new IdListException("Line " + lineNumber + " does not contain the ID column " +
                            options.getColumnName()
                                    .map(name -> "'" + name + "'")
                                    .orElseGet(() -> String.valueOf(columnIndex + 1)) + ".");
                }

                String id = record.get(columnIndex).strip();
                if (!id.isEmpty()) {
                    return new Entry(id, lineNumber, record.getRecordNumber());
                }
            }

            return null;
        } catch (UncheckedIOException e) {
            if (e.getCause() instanceof CharacterCodingException) {
                throw new IdListException("The ID file is not encoded in " + options.getEncoding() + ".",
                        e.getCause());
            }

            throw new IdListException("Failed to read the ID file at line " + parser.getCurrentLineNumber() + ".",
                    e.getCause());
        }
    }

    @Override
    public void close() throws IOException {
        parser.close();
    }
}
