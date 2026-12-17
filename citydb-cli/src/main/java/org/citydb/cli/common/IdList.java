/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.common;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import org.citydb.util.csv.IdListOptions;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

public class IdList {
    @JsonDeserialize(as = LinkedHashSet.class)
    private Set<String> ids;
    private String file;
    private Object column;
    private IdType type;
    private String delimiter;
    private Boolean header;
    private String quote;
    private String escape;
    private String commentMarker;
    private String encoding;

    public boolean hasSource() {
        return ids != null || file != null;
    }

    public boolean hasIds() {
        return ids != null && !ids.isEmpty();
    }

    public Set<String> getIds() {
        if (ids == null) {
            ids = new LinkedHashSet<>();
        }

        return ids;
    }

    public IdList setIds(Set<String> ids) {
        this.ids = ids;
        return this;
    }

    public Optional<Path> getFile() {
        return Optional.ofNullable(file != null ? Path.of(file) : null);
    }

    public IdList setFile(Path file) {
        return setFile(file != null ? file.toString() : null);
    }

    public IdList setFile(String file) {
        this.file = file;
        return this;
    }

    public Optional<String> getColumnName() {
        return Optional.ofNullable(column instanceof String name ? name : null);
    }

    @JsonIgnore
    public IdList setColumnName(String columnName) {
        setColumn(columnName);
        return this;
    }

    public Optional<Integer> getColumnNumber() {
        return Optional.ofNullable(column instanceof Integer number ? number : null);
    }

    @JsonIgnore
    public IdList setColumnNumber(int columnNumber) {
        setColumn(columnNumber);
        return this;
    }

    @JsonSetter("column")
    private void setColumn(Object column) {
        if (column == null
                || (column instanceof String name && !name.isBlank())
                || (column instanceof Integer number && number > 0)) {
            this.column = column;
        } else {
            throw new IllegalArgumentException("The ID column must be a name or a positive integer but was '" +
                    column + "'.");
        }
    }

    public IdType getType() {
        return type != null ? type : IdType.OBJECT_ID;
    }

    public IdList setType(IdType type) {
        this.type = type;
        return this;
    }

    public Optional<String> getDelimiter() {
        return Optional.ofNullable(delimiter);
    }

    public IdList setDelimiter(String delimiter) {
        this.delimiter = delimiter;
        return this;
    }

    public boolean hasHeader() {
        return getColumnName().isPresent() || Boolean.TRUE.equals(header);
    }

    public IdList setHeader(Boolean header) {
        this.header = header;
        return this;
    }

    public Optional<String> getQuote() {
        return Optional.ofNullable(quote);
    }

    public IdList setQuote(String quote) {
        this.quote = quote;
        return this;
    }

    public Optional<String> getEscape() {
        return Optional.ofNullable(escape);
    }

    public IdList setEscape(String escape) {
        this.escape = escape;
        return this;
    }

    public Optional<String> getCommentMarker() {
        return Optional.ofNullable(commentMarker);
    }

    public IdList setCommentMarker(String commentMarker) {
        this.commentMarker = commentMarker;
        return this;
    }

    public Optional<String> getEncoding() {
        return Optional.ofNullable(encoding);
    }

    public IdList setEncoding(String encoding) {
        this.encoding = encoding;
        return this;
    }

    public IdListOptions toIdListOptions() {
        IdListOptions options = IdListOptions.newInstance()
                .setDelimiter(delimiter)
                .setHeader(hasHeader())
                .setQuote(quote)
                .setEscape(escape)
                .setCommentMarker(commentMarker)
                .setEncoding(encoding);

        return getColumnName()
                .map(options::setColumnName)
                .orElseGet(() -> options.setColumnIndex(getColumnNumber().orElse(1) - 1));
    }
}
