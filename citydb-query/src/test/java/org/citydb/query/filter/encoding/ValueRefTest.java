/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.query.filter.encoding;

import org.citydb.query.filter.Filter;
import org.citydb.query.filter.common.FilterWalker;
import org.citydb.query.filter.common.Predicate;
import org.citydb.query.filter.common.Sign;
import org.citydb.query.filter.literal.PropertyRef;
import org.citydb.query.filter.literal.ValueRef;
import org.citydb.query.filter.operation.BinaryComparisonPredicate;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ValueRefTest {
    private static final String MISPLACED = "'@' is only allowed at the start of a path within a condition.";

    @Test
    void atIsTheValueOfTheStep() throws FilterParseException {
        ValueRef valueRef = assertInstanceOf(ValueRef.class, leftOperand("bldg:function[@ = '2000']"));
        assertTrue(valueRef.getTypeCast().isEmpty());
        assertEquals(Sign.PLUS, valueRef.getSign());
        assertInstanceOf(ValueRef.class, leftOperand("bldg:function[@='2000']"));
    }

    @Test
    void valuesCanHaveTypeCastAndSign() throws FilterParseException {
        ValueRef valueRef = assertInstanceOf(ValueRef.class, leftOperand("gen:storeys[@::int > 5]"));
        assertEquals("int", valueRef.getTypeCast().orElseThrow());

        valueRef = assertInstanceOf(ValueRef.class, leftOperand("gen:storeys[-@::int < 5]"));
        assertEquals("int", valueRef.getTypeCast().orElseThrow());
        assertEquals(Sign.MINUS, valueRef.getSign());
    }

    @Test
    void leadingAtIsRemovedFromPaths() throws FilterParseException {
        assertWritten("bldg:function[core:codeSpace = 'A'] IS NOT NULL",
                "bldg:function[@.core:codeSpace = 'A'] IS NOT NULL");
        assertWritten("gen:a[gen:b[1].gen:c = 'A'] IS NOT NULL", "gen:a[@.gen:b[1].gen:c = 'A'] IS NOT NULL");
        assertWritten("gen:a[gen:b[@ = 'B'].gen:c = 'A'] IS NOT NULL",
                "gen:a[@.gen:b[@ = 'B'].gen:c = 'A'] IS NOT NULL");
    }

    @Test
    void otherNamesWithAtAreProperties() throws FilterParseException {
        assertNames("gen:a@b", "gen:a@b");
        assertNames("gen:@", "gen:@");
        assertNames("@a", "@a");
        assertNames("\"@\"", "@");
        assertNames("\"@.x\"", "@", "x");
        assertNames("@\\.x", "@.x");

        PropertyRef propertyRef = assertInstanceOf(PropertyRef.class, leftOperand("gen:a[\"@\"::int = 5]"));
        assertEquals("@", propertyRef.getName().getLocalName());
        assertEquals("int", propertyRef.getTypeCast().orElseThrow());
    }

    @Test
    void atIsRejectedOutsideOfConditions() {
        for (String filter : List.of("@ = 'X'", "@::int = 5", "@.con:height > 5", "CASEI(@) = 'x'",
                "bldg:function[@ = '1'] IS NOT NULL AND @ = '2'")) {
            assertError(MISPLACED, filter);
        }
    }

    @Test
    void atIsRejectedAsLaterStep() {
        for (String filter : List.of("bldg:function.@ = 'X'", "bldg:function[1].@ = 'X'", "gen:a[1].@::int = 5",
                "gen:a[gen:b[1].@.gen:c = 'X'] IS NOT NULL",
                "gen:contact[gen:address.@.gen:city = 'X'] IS NOT NULL",
                "gen:contact[@.@ = 'X'] IS NOT NULL",
                "gen:contact[gen:floors.@::int = 5] IS NOT NULL")) {
            assertError(MISPLACED, filter);
        }
    }

    @Test
    void nothingCanFollowTheValue() {
        assertError("'@::int' cannot be continued with '.name'.", "gen:a[@::int.name = 5] IS NOT NULL");
        assertError("'@' cannot have a condition.", "gen:a[@[1] = 5] IS NOT NULL");
        assertError("'@::int' cannot have a condition.", "gen:a[@::int[1] = 5] IS NOT NULL");
    }

    @Test
    void propertiesNamedAtAreQuotedWhenWritten() throws FilterParseException {
        assertWritten("gen:a[\"@\" = 'A' AND @ = 'B'] IS NOT NULL", "gen:a[\"@\" = 'A' AND @ = 'B'] IS NOT NULL");
    }

    @Test
    void valuesSurviveWritingAndReading() throws FilterParseException {
        for (String filter : List.of(
                "bldg:function[@ = '2000'] IS NOT NULL",
                "bldg:function[NOT @ = '1000'] IS NOT NULL",
                "bldg:function[INDEX() = 1 AND @ = '2000'] IS NOT NULL",
                "bldg:function[@ = '2000' AND core:codeSpace = 'A'] IS NOT NULL",
                "bldg:function[@ IN ('1000', '2000')] IS NOT NULL",
                "bldg:function[@ IS NULL] IS NOT NULL",
                "core:objectId[@ LIKE 'DEBY%'] IS NOT NULL",
                "con:height[@ BETWEEN 10 AND 20] IS NOT NULL",
                "con:height[@ > 20].con:status = 'measured'",
                "con:height[(2 * @) > 40] IS NOT NULL",
                "con:height[-@ < 5] IS NOT NULL",
                "gen:owner[CASEI(@) = 'smith'] IS NOT NULL",
                "gen:storeys[@::int > 5] IS NOT NULL",
                "gen:storeys::int[@::double > 5] IS NOT NULL",
                "core:lod2Solid[S_INTERSECTS(@, BBOX(1.0, 2.0, 3.0, 4.0))] IS NOT NULL")) {
            assertWritten(filter, filter);

            String json = FilterJSONWriter.newInstance().write(Filter.ofText(filter).getExpression());
            Filter parsed = Filter.ofJSON(json);
            assertEquals(json, FilterJSONWriter.newInstance().write(parsed.getExpression()));
            assertEquals(1, countValueRefs(parsed), filter);
        }
    }

    @Test
    void jsonPropertiesOutsideOfConditionsAreRejected() {
        for (String property : List.of("@", "@::int", "@.con:height")) {
            assertThrows(FilterParseException.class, () -> Filter.ofJSON(
                    "{\"op\": \"=\", \"args\": [{\"property\": \"" + property + "\"}, 5]}"));
        }
    }

    @Test
    void valuesAreNotPassedToThePropertyResolver() throws FilterParseException {
        List<String> names = new ArrayList<>();
        Filter.ofText("bldg:function[@ = '2000' AND @.core:codeSpace = 'A'] IS NOT NULL", (propertyRef, step) -> {
            names.add(propertyRef.getName().getLocalName());
            return Optional.empty();
        });
        assertEquals(List.of("codeSpace", "function"), names);
    }

    private Object leftOperand(String path) throws FilterParseException {
        Predicate condition = FilterTextParser.newInstance().parse(path, PropertyRef.class).getFilter().orElseThrow();
        return assertInstanceOf(BinaryComparisonPredicate.class, condition).getLeftOperand();
    }

    private int countValueRefs(Filter filter) {
        int[] count = new int[1];
        filter.getExpression().accept(new FilterWalker() {
            @Override
            public void visit(ValueRef valueRef) {
                count[0]++;
            }
        });

        return count[0];
    }

    private void assertWritten(String expected, String filter) throws FilterParseException {
        assertEquals(expected, FilterTextWriter.newInstance().write(FilterTextParser.newInstance().parse(filter)));
    }

    private void assertError(String message, String filter) {
        assertEquals(message, assertThrows(FilterParseException.class,
                () -> FilterTextParser.newInstance().parse(filter), filter).getMessage());
    }

    private void assertNames(String path, String... names) throws FilterParseException {
        assertEquals(List.of(names), FilterTextParser.newInstance().parse(path, PropertyRef.class).downStream()
                .map(PropertyRef::getName)
                .map(name -> name.getPrefix().map(prefix -> prefix + ":").orElse("") + name.getLocalName())
                .toList());
    }
}
