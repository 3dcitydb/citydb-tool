/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.csv;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;

public class IdListReader implements AutoCloseable {
    private final CsvReader reader;
    private final int columnIndex;
    private final IdListOptions options;
    private Entry current;
    private Entry next;

    private record Entry(String id, long lineNumber, long recordNumber) {
    }

    private IdListReader(CsvReader reader, int columnIndex, IdListOptions options) {
        this.reader = reader;
        this.options = options;
        this.columnIndex = columnIndex;
    }

    public static IdListReader of(Path file, IdListOptions options) throws IdListException, IOException {
        Objects.requireNonNull(file, "The input file must not be null.");
        Objects.requireNonNull(options, "The ID list options must not be null.");

        CsvReader reader = createReader(file, options);
        try {
            return new IdListReader(reader, getColumnIndex(reader, options), options);
        } catch (Throwable e) {
            reader.close();
            throw e;
        }
    }

    private static CsvReader createReader(Path file, IdListOptions options) throws IdListException, IOException {
        try {
            return CsvReader.of(file, options.toCsvOptions());
        } catch (CsvException e) {
            throw wrap(e);
        }
    }

    private static int getColumnIndex(CsvReader reader, IdListOptions options) throws IdListException {
        Integer columnIndex = options.getColumnIndex().orElse(null);
        String columnName = options.getColumnName().orElse(null);
        if (columnIndex == null && columnName == null) {
            throw new IdListException("No column index or name provided.");
        } else if (columnIndex == null) {
            try {
                columnIndex = reader.getColumnIndex(columnName);
            } catch (CsvException e) {
                throw wrap(e);
            }
        } else if (columnIndex < 0) {
            throw new IdListException("The column index must be a non-negative integer but was " + columnIndex + ".");
        }

        return columnIndex;
    }

    private static IdListException wrap(CsvException e) {
        return e instanceof IdListException idListException
                ? idListException
                : new IdListException(e.getMessage(), e);
    }

    public IdListOptions getOptions() {
        return options;
    }

    public List<String> getHeader() {
        return reader.getHeader();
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
            while (reader.hasNext()) {
                CsvReader.Row row = reader.next();
                if (columnIndex >= row.size()) {
                    throw new IdListException("Line " + row.lineNumber() + " does not contain the ID column " +
                            options.getColumnName()
                                    .map(name -> "'" + name + "'")
                                    .orElseGet(() -> String.valueOf(columnIndex + 1)) + ".");
                }

                String id = row.get(columnIndex).strip();
                if (!id.isEmpty()) {
                    return new Entry(id, row.lineNumber(), row.recordNumber());
                }
            }

            return null;
        } catch (CsvException e) {
            throw wrap(e);
        }
    }

    @Override
    public void close() throws IOException {
        reader.close();
    }
}
