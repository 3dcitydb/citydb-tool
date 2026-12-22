/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.csv;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

public class IdListOptions {
    public static final String DEFAULT_DELIMITER = CsvOptions.DEFAULT_DELIMITER;
    public static final String DEFAULT_QUOTE_CHARACTER = CsvOptions.DEFAULT_QUOTE_CHARACTER;
    public static final String DEFAULT_COMMENT_MARKER = CsvOptions.DEFAULT_COMMENT_MARKER;
    public static final String DEFAULT_ENCODING = CsvOptions.DEFAULT_ENCODING;

    private Integer columnIndex;
    private String columnName;
    private String delimiter;
    private String quote;
    private String escape;
    private String commentMarker;
    private Boolean header;
    private String encoding;

    public static IdListOptions newInstance() {
        return new IdListOptions();
    }

    public Optional<Integer> getColumnIndex() {
        return Optional.ofNullable(columnIndex);
    }

    public IdListOptions setColumnIndex(int columnIndex) {
        this.columnIndex = columnIndex;
        columnName = null;
        return this;
    }

    public Optional<String> getColumnName() {
        return Optional.ofNullable(columnName);
    }

    public IdListOptions setColumnName(String columnName) {
        this.columnName = columnName;
        columnIndex = null;
        return this;
    }

    public String getDelimiter() {
        return delimiter != null && !delimiter.isEmpty() ? delimiter : DEFAULT_DELIMITER;
    }

    public IdListOptions setDelimiter(String delimiter) {
        this.delimiter = delimiter;
        return this;
    }

    public String getQuote() {
        return quote != null && !quote.isEmpty() ? quote : DEFAULT_QUOTE_CHARACTER;
    }

    public IdListOptions setQuote(String quote) {
        this.quote = quote;
        return this;
    }

    public Optional<String> getEscape() {
        return Optional.ofNullable(escape != null && !escape.isEmpty() ? escape : null);
    }

    public IdListOptions setEscape(String escape) {
        this.escape = escape;
        return this;
    }

    public String getCommentMarker() {
        return commentMarker != null && !commentMarker.isEmpty() ? commentMarker : DEFAULT_COMMENT_MARKER;
    }

    public IdListOptions setCommentMarker(String commentMarker) {
        this.commentMarker = commentMarker;
        return this;
    }

    public boolean hasHeader() {
        return header != null ? header : true;
    }

    public IdListOptions setHeader(Boolean header) {
        this.header = header;
        return this;
    }

    boolean requiresHeader() {
        return hasHeader() || columnName != null;
    }

    public String getEncoding() {
        return encoding != null && !encoding.isEmpty() ? encoding : DEFAULT_ENCODING;
    }

    public IdListOptions setEncoding(String encoding) {
        this.encoding = encoding;
        return this;
    }

    public IdListReader parse(Path file) throws IdListException, IOException {
        return IdListReader.of(file, this);
    }

    CsvOptions toCsvOptions() {
        return CsvOptions.newInstance()
                .setDelimiter(delimiter)
                .setQuote(quote)
                .setEscape(escape)
                .setCommentMarker(commentMarker)
                .setHeader(requiresHeader())
                .setEncoding(encoding);
    }
}
