/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the part of the {@code --attributes} grammar that is decided before a
 * property path is resolved: the {@code column=path} split, the column names
 * that are not available, and the rejection of input that is not a plain
 * property path.
 * <p>
 * Everything past that point needs the schema mapping of a database (name
 * resolution is the whole purpose of the path syntax) and is covered end to
 * end by {@code AttributeProjectionRailwaySceneIT}. The cases here therefore
 * pass no {@link PathCompiler}: each must fail before one would be used.
 * What they guard is the quality of the error a user gets for a mistyped
 * mapping — in particular that it names the offending token, since a long
 * mapping list is otherwise hard to debug.
 */
class AttributeProjectionParserTest {

    @Test
    void noTokensMeansNoProjection() {
        // null is the "export every top-level attribute" sentinel, and it
        // must not require a schema mapping.
        assertNull(AttributeProjection.parse(null, null));
        assertNull(AttributeProjection.parse(List.of(), null));
    }

    @Test
    void mappingsCannotBeResolvedWithoutASchemaMapping() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> AttributeProjection.parse(List.of("h=con:height"), null));
        assertTrue(e.getMessage().contains("schema mapping"), e.getMessage());
    }

    @Test
    void aMappingNeedsAColumnNameBeforeTheFirstEqualsSign() {
        assertFails("con:height", "--attributes[0]", "missing '='");
        assertFails("=con:height", "output column is empty");
        assertFails("   ", "must not be empty");
        // The only '=' sits inside a step predicate, so the column name is
        // missing — it must not be mistaken for the separator.
        assertFails("bldg:address[core:city = 'Berlin'].core:street", "missing '='");
    }

    @Test
    void theOutputColumnMustBePassableOnTheCommandLine() {
        // The CLI splits --attributes on commas.
        assertFails("a,b=con:height", "reserved character");
    }

    @Test
    void theColumnsEveryAttributeTableAlreadyHasCannotBeMapped() {
        // The writers fill these themselves; a mapping would be ignored or,
        // for OID, change the type of the column ArcGIS picks features by.
        assertFails("OBJECTID=core:identifier", "output column 'OBJECTID' is reserved");
        assertFails("OID=core:id", "is reserved");
        assertFails("featureType=core:name", "is reserved");
        assertFails("objectid=core:objectId", "is reserved");
    }

    @Test
    void aNegatedPathIsRejectedInsteadOfSilentlyLosingItsSign() {
        assertFails("h=-con:height", "cannot be negated");
    }

    @Test
    void theExpressionMustBeASinglePropertyPath() {
        assertFails("h=", "property path of output column 'h' is empty");
        assertFails("h=COUNT()", "property path of output column 'h' is empty");
        // The numeric aggregates are recognised as wrappers too, however they
        // are capitalised; otherwise the CQL2 parser would reject them as
        // unknown functions.
        assertFails("h=MIN()", "property path of output column 'h' is empty");
        assertFails("h=max( )", "property path of output column 'h' is empty");
        assertFails("h=Sum()", "property path of output column 'h' is empty");
        assertFails("h=AVG()", "property path of output column 'h' is empty");
        // A comparison is a filter, not a path; conditions belong in brackets.
        assertFails("h=con:height > 20", "expected a property path");
        assertFails("h='text'", "expected a property path");
        assertFails("h=con:height[", "not a valid property path");
    }

    @Test
    void errorsNameThePositionOfTheOffendingToken() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> AttributeProjectionParser.parse(List.of("h=con:height > 20", "broken"), null));
        assertTrue(e.getMessage().startsWith("--attributes[0]: 'con:height > 20': "), e.getMessage());
    }

    private static void assertFails(String token, String... expectedFragments) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> AttributeProjectionParser.parse(List.of(token), null));
        for (String fragment : expectedFragments) {
            assertTrue(e.getMessage().contains(fragment),
                    "expected '" + fragment + "' in: " + e.getMessage());
        }
    }
}
