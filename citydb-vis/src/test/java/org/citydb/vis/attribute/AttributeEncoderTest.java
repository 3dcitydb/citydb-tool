/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.citydb.model.common.Name;
import org.citydb.model.feature.Feature;
import org.citydb.model.property.ArrayValue;
import org.citydb.model.property.Attribute;
import org.citydb.vis.model.AttrField;
import org.citydb.vis.model.AttrType;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins what {@link AttributeEncoder} writes to an attribute-table cell:
 * the default extraction without a projection, and — with one — how the
 * values a property path yields are aggregated and typed.
 * <p>
 * The projection cases assemble {@link CompiledPath}s by hand. Resolving a
 * user-typed path needs the schema mapping of a database, which a unit
 * test does not have; {@link PathEvaluatorTest} pins the path walk and the
 * step predicates the same way, and {@code AttributeProjectionRailwaySceneIT}
 * covers parsing and resolution end to end. The failure mode being guarded
 * is silent: a dropped aggregate or a mistyped cell produces an empty or
 * wrong value in the exported I3S / 3D Tiles table, never an error.
 * <p>
 * Also covers the schema side — {@link AttributeEncoder#trackFieldTypes} plus
 * {@link AttributeEncoder#finalizeFields} — where the type-promotion rules
 * decide the binary layout both writers commit to.
 */
class AttributeEncoderTest {
    private static final Name BUILDING = Name.of("Building");

    // ---- default extraction (no projection) --------------------------------

    @Test
    void defaultExtractionEmitsEveryTopLevelAttributeAutoDetected() {
        Feature feature = Feature.of(Name.of("Building"))
                .addAttribute(attr("storeys").setIntValue(4L))
                .addAttribute(attr("height").setDoubleValue(12.5))
                .addAttribute(attr("class").setStringValue("residential"))
                .addAttribute(attr("built").setTimeStamp(
                        OffsetDateTime.of(2020, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC)))
                .addAttribute(attr("ref").setURI("https://example.org/a"))
                .addAttribute(attr("tags").setArrayValue(ArrayValue.ofString(List.of("a", "b"))))
                // No value in any slot and no 'value' child: contributes nothing.
                .addAttribute(attr("empty"));

        Map<String, Object> values = new AttributeEncoder().extractAttributes(feature);

        assertEquals(4L, values.get("storeys"));
        assertEquals(12.5, values.get("height"));
        assertEquals("residential", values.get("class"));
        assertEquals("2020-01-02T03:04:05Z", values.get("built"));
        assertEquals("https://example.org/a", values.get("ref"));
        assertEquals("a; b", values.get("tags"));
        assertFalse(values.containsKey("empty"), "value-less attributes must be dropped, not null-mapped");
        assertEquals(6, values.size());
    }

    @Test
    void autoDetectionFollowsIntDoubleStringPriorityAndRecursesIntoValueChild() {
        Feature feature = Feature.of(Name.of("Building"))
                // All three slots populated at once — the documented priority
                // order (int -> double -> string) decides, not the setter order.
                .addAttribute(attr("multi")
                        .setStringValue("as-string")
                        .setDoubleValue(1.5)
                        .setIntValue(7L))
                // No direct value, but a nested 'value' sub-attribute: the
                // auto-detect chain falls through into it.
                .addAttribute(attr("measure")
                        .addProperty(attr("uom").setStringValue("m"))
                        .addProperty(attr("value").setDoubleValue(3.25)))
                // Nested children, but none named 'value' — no fallback exists.
                .addAttribute(attr("wrapper")
                        .addProperty(attr("other").setStringValue("ignored")));

        Map<String, Object> values = new AttributeEncoder().extractAttributes(feature);

        assertEquals(7L, values.get("multi"));
        assertEquals(3.25, values.get("measure"));
        assertFalse(values.containsKey("wrapper"),
                "fallback must only fire for a child literally named 'value'");
    }

    @Test
    void featureWithoutAttributesExtractsNothing() {
        assertTrue(new AttributeEncoder().extractAttributes(Feature.of(Name.of("Building"))).isEmpty());
    }

    // ---- projection: aggregates -------------------------------------------

    @Test
    void aggregatesReduceTheValuesOfAPathToOneCell() {
        Feature feature = Feature.of(BUILDING)
                .addAttribute(attr("usage").setStringValue("living"))
                .addAttribute(attr("usage").setStringValue("office"))
                .addAttribute(attr("usage").setStringValue("retail"));
        CompiledPath usage = path(child("usage"), column("val_string"));

        Map<String, Object> values = extract(feature,
                mapping("first", AttributeProjection.Aggregate.FIRST, usage),
                mapping("last", AttributeProjection.Aggregate.LAST, usage),
                mapping("count", AttributeProjection.Aggregate.COUNT, usage),
                mapping("all", AttributeProjection.Aggregate.ALL, usage));

        assertEquals("living", values.get("first"));
        assertEquals("retail", values.get("last"));
        assertEquals(3L, values.get("count"));
        assertEquals("living; office; retail", values.get("all"));
        // Mapping order is the user-typed declaration order.
        assertEquals(List.of("first", "last", "count", "all"), List.copyOf(values.keySet()));
    }

    @Test
    void allKeepsTheTypeOfASingleValueAndJoinsSeveralIntoText() {
        Feature single = Feature.of(BUILDING)
                .addAttribute(attr("height").setDoubleValue(12.5));
        Feature several = Feature.of(BUILDING)
                .addAttribute(attr("height").setDoubleValue(12.5))
                .addAttribute(attr("height").setDoubleValue(8.0))
                .addAttribute(attr("usage").setStringValue("living"))
                .addAttribute(attr("usage").setStringValue("office"));
        AttributeEncoder encoder = new AttributeEncoder();
        encoder.setProjection(new AttributeProjection(List.of(
                mapping("height", AttributeProjection.Aggregate.ALL, path(child("height"), column("val_double"))),
                mapping("usage", AttributeProjection.Aggregate.ALL, path(child("usage"), column("val_string"))))));

        // One number stays a number, so a column of single values is numeric.
        assertEquals(12.5, encoder.extractAttributes(single).get("height"));
        assertEquals(0, encoder.getJoinedNumbers("height"));

        Map<String, Object> values = encoder.extractAttributes(several);
        assertEquals("12.5; 8.0", values.get("height"));
        assertEquals("living; office", values.get("usage"));
        // Joined numbers turn the whole column into text, which is reported
        // when the export is done; joined strings change nothing and are not.
        assertEquals(1, encoder.getJoinedNumbers("height"));
        assertEquals(0, encoder.getJoinedNumbers("usage"));
    }

    @Test
    void countAlwaysYieldsACellWhileOtherAggregatesDropTheColumn() {
        Feature feature = Feature.of(BUILDING)
                .addAttribute(attr("usage").setStringValue("living"));
        CompiledPath absent = path(child("absent"), column("val_string"));

        Map<String, Object> values = extract(feature,
                mapping("missingCount", AttributeProjection.Aggregate.COUNT, absent),
                mapping("missingAll", AttributeProjection.Aggregate.ALL, absent),
                mapping("missingFirst", AttributeProjection.Aggregate.FIRST, absent),
                mapping("missingLast", AttributeProjection.Aggregate.LAST, absent));

        // "how many X?" must answer 0 rather than vanishing from the table.
        assertEquals(0L, values.get("missingCount"));
        assertFalse(values.containsKey("missingAll"));
        assertFalse(values.containsKey("missingFirst"));
        assertFalse(values.containsKey("missingLast"));
    }

    @Test
    void valuelessRowsAreDroppedBeforeAggregation() {
        // The middle occurrence carries no value in the selected column: it
        // must not appear as "null" in the joined string nor inflate the count.
        Feature feature = Feature.of(BUILDING)
                .addAttribute(attr("usage").setStringValue("living"))
                .addAttribute(attr("usage"))
                .addAttribute(attr("usage").setStringValue("office"));
        CompiledPath usage = path(child("usage"), column("val_string"));

        Map<String, Object> values = extract(feature,
                mapping("all", AttributeProjection.Aggregate.ALL, usage),
                mapping("count", AttributeProjection.Aggregate.COUNT, usage),
                mapping("last", AttributeProjection.Aggregate.LAST, usage));

        assertEquals("living; office", values.get("all"));
        assertEquals(2L, values.get("count"));
        assertEquals("office", values.get("last"));
    }

    @Test
    void objectsWithoutAValueAreCountedButNeverWrittenToACell() {
        // A path that ends on a complex attribute (no column selected) yields
        // the attributes themselves. COUNT answers "how many"; the other
        // aggregates have nothing that fits a table cell.
        Feature feature = Feature.of(BUILDING)
                .addAttribute(attr("reference").addProperty(attr("system").setStringValue("A")))
                .addAttribute(attr("reference").addProperty(attr("system").setStringValue("B")));
        CompiledPath references = path(child("reference"));

        Map<String, Object> values = extract(feature,
                mapping("count", AttributeProjection.Aggregate.COUNT, references),
                mapping("first", AttributeProjection.Aggregate.FIRST, references),
                mapping("all", AttributeProjection.Aggregate.ALL, references));

        assertEquals(2L, values.get("count"));
        assertFalse(values.containsKey("first"));
        assertFalse(values.containsKey("all"), "an object must never be toString()ed into a cell");
    }

    // ---- projection: feature types and cell values ------------------------

    @Test
    void aFeatureTypeThePathDoesNotResolveForGetsNoValueNotEvenACount() {
        // The mapping was compiled for Building only (the property does not
        // exist on other types). A zero count on a Road would claim the
        // property was looked at.
        Feature road = Feature.of(Name.of("Road"))
                .addAttribute(attr("usage").setStringValue("living"));
        CompiledPath usage = path(child("usage"), column("val_string"));

        Map<String, Object> values = extract(road,
                mapping("count", AttributeProjection.Aggregate.COUNT, usage),
                mapping("first", AttributeProjection.Aggregate.FIRST, usage));

        assertTrue(values.isEmpty());
    }

    @Test
    void cellValuesKeepNumbersAndRenderEverythingElseAsText() {
        Feature feature = Feature.of(BUILDING)
                .setCreationDate(OffsetDateTime.of(2019, 5, 6, 7, 8, 9, 0, ZoneOffset.UTC))
                .addAttribute(attr("storeys").setIntValue(4L))
                .addAttribute(attr("height").setDoubleValue(12.5))
                .addAttribute(attr("built").setTimeStamp(
                        OffsetDateTime.of(2020, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC)));

        Map<String, Object> values = extract(feature,
                mapping("storeys", AttributeProjection.Aggregate.FIRST, path(child("storeys"), column("val_int"))),
                mapping("height", AttributeProjection.Aggregate.FIRST, path(child("height"), column("val_double"))),
                mapping("built", AttributeProjection.Aggregate.FIRST, path(child("built"), column("val_timestamp"))),
                mapping("created", AttributeProjection.Aggregate.FIRST, path(column("creation_date"))),
                mapping("ended", AttributeProjection.Aggregate.FIRST, path(column("termination_date"))));

        assertEquals(4L, values.get("storeys"));
        assertEquals(12.5, values.get("height"));
        // Timestamps stay comparable inside the evaluator and are rendered
        // to ISO-8601 only when written, so both writers see a string.
        assertEquals("2020-01-02T03:04:05Z", values.get("built"));
        assertEquals("2019-05-06T07:08:09Z", values.get("created"));
        assertFalse(values.containsKey("ended"), "an absent feature field must drop its column");
    }

    // ---- static array formatting ------------------------------------------

    @Test
    void formatArrayValueReturnsNullForNullAndEmptyArrays() {
        assertNull(ColumnAccessor.formatArrayValue(null));
        assertNull(ColumnAccessor.formatArrayValue(ArrayValue.newInstance()),
                "an empty array must read as no value so aggregators drop the row");
        assertEquals("1; 2.5; true; x",
                ColumnAccessor.formatArrayValue(ArrayValue.ofList(List.of(1L, 2.5, true, "x"))));
    }

    // ---- schema finalization ----------------------------------------------

    @Test
    void finalizeFieldsLeadsWithTheFixedIdentityTriple() {
        List<AttrField> fields = new AttributeEncoder().finalizeFields(0);

        assertEquals(List.of(
                new AttrField("featureType", AttrType.STRING),
                new AttrField("OID", AttrType.OID),
                new AttrField("OBJECTID", AttrType.STRING)), fields);
    }

    @Test
    void withoutProjectionUserFieldsAreAlphabeticalForReproducibleOutput() {
        AttributeEncoder encoder = new AttributeEncoder();
        encoder.trackFieldTypes(Map.of("zulu", "z", "alpha", "a", "mike", "m"));

        assertEquals(List.of("featureType", "OID", "OBJECTID", "alpha", "mike", "zulu"),
                names(encoder.finalizeFields(1)));
    }

    @Test
    void projectionPreservesDeclarationOrderAndDropsNeverPopulatedColumns() {
        AttributeEncoder encoder = new AttributeEncoder();
        encoder.setProjection(new AttributeProjection(List.of(
                mapping("zulu", AttributeProjection.Aggregate.FIRST, path(child("z"))),
                mapping("typo", AttributeProjection.Aggregate.FIRST, path(child("nonexistent"))),
                mapping("alpha", AttributeProjection.Aggregate.FIRST, path(child("a"))))));
        encoder.trackFieldTypes(Map.of("zulu", "z-value", "alpha", 1L));

        // Declaration order wins over alphabetical; 'typo' never produced a
        // value on any feature and is left out of the schema entirely.
        assertEquals(List.of("featureType", "OID", "OBJECTID", "zulu", "alpha"),
                names(encoder.finalizeFields(1)));
    }

    @Test
    void mixedValueClassesPromoteToTheWidestType() {
        AttributeEncoder encoder = new AttributeEncoder();
        encoder.trackFieldTypes(Map.of("mixedNum", 1L, "mixedStr", 2L, "pureInt", 3L));
        encoder.trackFieldTypes(Map.of("mixedNum", 1.5, "mixedStr", "text", "pureInt", 4L));

        Map<String, AttrType> types = types(encoder.finalizeFields(2));
        assertEquals(AttrType.DOUBLE, types.get("mixedNum"), "INT + DOUBLE -> DOUBLE");
        assertEquals(AttrType.STRING, types.get("mixedStr"), "any STRING involvement -> STRING");
        assertEquals(AttrType.INT, types.get("pureInt"));
    }

    @Test
    void longsOutsideInt32RangePromoteToDoubleRatherThanTruncate() {
        AttributeEncoder encoder = new AttributeEncoder();
        encoder.trackFieldTypes(Map.of(
                "maxInt", (long) Integer.MAX_VALUE,
                "minInt", (long) Integer.MIN_VALUE,
                "tooBig", Integer.MAX_VALUE + 1L,
                "tooSmall", Integer.MIN_VALUE - 1L));

        Map<String, AttrType> types = types(encoder.finalizeFields(1));
        assertEquals(AttrType.INT, types.get("maxInt"), "Int32 bounds are inclusive");
        assertEquals(AttrType.INT, types.get("minInt"));
        assertEquals(AttrType.DOUBLE, types.get("tooBig"));
        assertEquals(AttrType.DOUBLE, types.get("tooSmall"));
    }

    @Test
    void sparseIntFieldsPromoteToDoubleSoMissingValuesCanBeNaN() {
        AttributeEncoder encoder = new AttributeEncoder();
        // 'storeys' is present on 1 of 3 features; 'always' on all 3.
        encoder.trackFieldTypes(Map.of("storeys", 4L, "always", 1L));
        encoder.trackFieldTypes(Map.of("always", 2L));
        encoder.trackFieldTypes(Map.of("always", 3L));

        Map<String, AttrType> types = types(encoder.finalizeFields(3));
        assertEquals(AttrType.DOUBLE, types.get("storeys"),
                "a gap-carrying INT column must widen to DOUBLE so NaN can mark the gaps");
        assertEquals(AttrType.INT, types.get("always"));
    }

    @Test
    void gapPromotionAppliesOnlyToIntColumns() {
        AttributeEncoder encoder = new AttributeEncoder();
        // Both columns are present on 1 of 3 features, but only INT carries
        // the NaN-for-missing concern — STRING and DOUBLE stay as they are.
        encoder.trackFieldTypes(Map.of("text", "x", "real", 1.5));
        encoder.trackFieldTypes(Map.of());
        encoder.trackFieldTypes(Map.of());

        Map<String, AttrType> types = types(encoder.finalizeFields(3));
        assertEquals(AttrType.STRING, types.get("text"));
        assertEquals(AttrType.DOUBLE, types.get("real"));
    }

    // ---- fixtures ----------------------------------------------------------

    private static Attribute attr(String localName) {
        return Attribute.of(Name.of(localName));
    }

    private static CompiledPath.Step child(String localName) {
        return CompiledPath.Step.child(Name.of(localName), null, null);
    }

    private static CompiledPath.Step column(String column) {
        return CompiledPath.Step.column(column);
    }

    private static CompiledPath path(CompiledPath.Step... steps) {
        return new CompiledPath(List.of(steps), false);
    }

    /** A mapping whose path is compiled for {@link #BUILDING} only. */
    private static AttributeProjection.Mapping mapping(String outputColumn,
                                                       AttributeProjection.Aggregate aggregate,
                                                       CompiledPath path) {
        return new AttributeProjection.Mapping(outputColumn, aggregate, Map.of(BUILDING, path));
    }

    /** Install the mappings and evaluate them against {@code feature}. */
    private static Map<String, Object> extract(Feature feature, AttributeProjection.Mapping... mappings) {
        AttributeEncoder encoder = new AttributeEncoder();
        encoder.setProjection(new AttributeProjection(List.of(mappings)));
        return encoder.extractAttributes(feature);
    }

    private static List<String> names(List<AttrField> fields) {
        return fields.stream().map(AttrField::name).toList();
    }

    private static Map<String, AttrType> types(List<AttrField> fields) {
        return fields.stream().collect(
                java.util.stream.Collectors.toMap(AttrField::name, AttrField::type));
    }
}
