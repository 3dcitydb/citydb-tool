/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.csv;

import org.apache.commons.csv.CSVFormat;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

public class CsvOptions {
    public static final String DEFAULT_DELIMITER = ",";
    public static final String DEFAULT_QUOTE_CHARACTER = "\"";
    public static final String DEFAULT_COMMENT_MARKER = "#";
    public static final String DEFAULT_ENCODING = StandardCharsets.UTF_8.name();

    private String delimiter;
    private String quote;
    private String escape;
    private String commentMarker;
    private Boolean header;
    private String encoding;

    public static CsvOptions newInstance() {
        return new CsvOptions();
    }

    public String getDelimiter() {
        return delimiter != null && !delimiter.isEmpty() ? delimiter : DEFAULT_DELIMITER;
    }

    public CsvOptions setDelimiter(String delimiter) {
        this.delimiter = delimiter;
        return this;
    }

    public String getQuote() {
        return quote != null && !quote.isEmpty() ? quote : DEFAULT_QUOTE_CHARACTER;
    }

    public CsvOptions setQuote(String quote) {
        this.quote = quote;
        return this;
    }

    public Optional<String> getEscape() {
        return Optional.ofNullable(escape != null && !escape.isEmpty() ? escape : null);
    }

    public CsvOptions setEscape(String escape) {
        this.escape = escape;
        return this;
    }

    public String getCommentMarker() {
        return commentMarker != null && !commentMarker.isEmpty() ? commentMarker : DEFAULT_COMMENT_MARKER;
    }

    public CsvOptions setCommentMarker(String commentMarker) {
        this.commentMarker = commentMarker;
        return this;
    }

    public boolean hasHeader() {
        return header != null ? header : true;
    }

    public CsvOptions setHeader(Boolean header) {
        this.header = header;
        return this;
    }

    public String getEncoding() {
        return encoding != null && !encoding.isEmpty() ? encoding : DEFAULT_ENCODING;
    }

    public CsvOptions setEncoding(String encoding) {
        this.encoding = encoding;
        return this;
    }

    CSVFormat toCSVFormat() {
        CSVFormat.Builder builder = CSVFormat.DEFAULT.builder()
                .setDelimiter(getDelimiter())
                .setQuote(getQuote().charAt(0))
                .setEscape(getEscape().map(escape -> escape.charAt(0)).orElse(null))
                .setCommentMarker(getCommentMarker().charAt(0))
                .setIgnoreEmptyLines(true)
                .setIgnoreSurroundingSpaces(true)
                .setAllowMissingColumnNames(true);

        if (hasHeader()) {
            builder.setHeader()
                    .setSkipHeaderRecord(true);
        }

        return builder.get();
    }
}
