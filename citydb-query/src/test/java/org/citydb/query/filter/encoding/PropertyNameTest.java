/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.query.filter.encoding;

import org.citydb.query.filter.literal.PropertyRef;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PropertyNameTest {

    @Test
    void dotsSeparateNames() throws FilterParseException {
        assertNames("gen:a.b", "gen:a", "b");
        assertNames("\"gen:a.b\"", "gen:a", "b");
        assertNames("gen:a.", "gen:a");
        assertThrows(FilterParseException.class, () -> names("gen:a..b"));
        assertThrows(FilterParseException.class, () -> names("."));
    }

    @Test
    void escapedDotsBelongToTheName() throws FilterParseException {
        assertNames("gen:a\\.b", "gen:a.b");
        assertNames("\"gen:a\\.b\"", "gen:a.b");
        assertNames("\"gen:a b\\.c.gen:d\\.e\"", "gen:a b.c", "gen:d.e");
        assertNames("gen:a\\.b[1].gen:c\\.d", "gen:a.b", "gen:c.d");
        assertNames("1\\.5", "1.5");
    }

    @Test
    void otherBackslashesAreKept() throws FilterParseException {
        assertNames("gen:a\\b", "gen:a\\b");
        assertNames("gen:a\\\\b", "gen:a\\\\b");
        assertNames("\"gen:a\\\\b\"", "gen:a\\b");
        assertNames("\"gen:a\\\"b\"", "gen:a\"b");
    }

    @Test
    void quotedNamesDecodeOnlyKnownEscapes() throws FilterParseException {
        assertNames("\"gen:a\\data\"", "gen:a\\data");
        assertNames("\"gen:a\\1\"", "gen:a\\1");
        assertNames("\"gen:a\\nb\"", "gen:a\nb");
        assertNames("gen:a\\nb", "gen:a\\nb");
    }

    @Test
    void typeCastsFollowEscapedNames() throws FilterParseException {
        for (String path : List.of("gen:a\\.b::double", "\"gen:a\\.b\"::double")) {
            PropertyRef propertyRef = FilterTextParser.newInstance().parse(path, PropertyRef.class);
            assertEquals("a.b", propertyRef.getName().getLocalName());
            assertEquals("double", propertyRef.getTypeCast().orElseThrow());
        }
    }

    @Test
    void stringLiteralsAreNotAffected() throws FilterParseException {
        assertEquals("gen:c\\.d = 'x\"y.z'", write("gen:c\\.d = 'x\"y.z'"));
        assertNames("\"gen:it's a\\.b\"", "gen:it's a.b");
    }

    @Test
    void namesSurviveWritingAndReading() throws FilterParseException {
        for (String name : List.of("a.b", "a\\b", "a.b.c")) {
            PropertyRef propertyRef = PropertyRef.of("gen:" + name);
            propertyRef.child(PropertyRef.of("gen:c.d"));
            assertNames(FilterTextWriter.newInstance().write(propertyRef), "gen:" + name, "gen:c.d");
        }
    }

    @Test
    void namesAreQuotedWhenNeeded() throws FilterParseException {
        for (String filter : List.of(
                "gen:a.date = 'x'",
                "\"date\" = 'x'",
                "\"date\"::string = 'x'",
                "\"date.gen:x\" = 'x'",
                "\"5\" = 5",
                "\"1.5\" = 5",
                "\"gen:my name\" = 'x'",
                "\"gen:my-name\" = 5",
                "\"gen:it's\" = 'x'",
                "\"gen:a\\\"b\" = 'x'",
                "\"gen:a b\\\\c\\.d\" = 'x'",
                "\"gen:a.@\" = 'x'",
                "my\\.ns:height = 5",
                "\"my\\\"ns:height\" = 5",
                "\"my\\.ns:a b\" = 5",
                "\"gen:a\\nb\\rc\" = 'x'",
                "-\"gen:my-name\" < 5",
                "\"gen:a b::int.gen:c\"::double = 5",
                "\"gen:a b\"[1].gen:c = 'x'",
                "gen:a[1].\"gen:my name\" = 'x'",
                "gen:a[1].\"gen:b.gen:my name\"::int[2].\"date\" = 5",
                "gen:a[\"gen:my name\" = 'x'].gen:b = 'y'")) {
            assertEquals(filter, write(filter));

            String json = FilterJSONWriter.newInstance().write(FilterTextParser.newInstance().parse(filter));
            assertEquals(json, FilterJSONWriter.newInstance().write(FilterJSONParser.newInstance().parse(json)));
        }
    }

    @Test
    void quotedNamesCanFollowConditions() throws FilterParseException {
        assertNames("gen:a[1].\"gen:my name.gen:b\"", "gen:a", "gen:my name", "gen:b");
        assertNames("gen:a[1].\"@\"", "gen:a", "@");
        assertThrows(FilterParseException.class, () -> names("gen:a[1]."));
        assertThrows(FilterParseException.class, () -> names("gen:a[1]\"gen:b\""));
    }

    private String write(String filter) throws FilterParseException {
        return FilterTextWriter.newInstance().write(FilterTextParser.newInstance().parse(filter));
    }

    private void assertNames(String path, String... names) throws FilterParseException {
        assertEquals(List.of(names), names(path));
    }

    private List<String> names(String path) throws FilterParseException {
        return FilterTextParser.newInstance().parse(path, PropertyRef.class).first().downStream()
                .map(PropertyRef::getName)
                .map(name -> name.getPrefix().map(prefix -> prefix + ":").orElse("") + name.getLocalName())
                .toList();
    }
}
