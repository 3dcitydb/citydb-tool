/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.citydb.model.address.Address;
import org.citydb.model.common.Name;
import org.citydb.model.feature.Feature;
import org.citydb.model.property.AddressProperty;
import org.citydb.model.property.Attribute;
import org.citydb.model.property.FeatureProperty;
import org.citydb.model.property.PropertyDescriptor;
import org.citydb.model.property.RelationType;
import org.citydb.vis.attribute.PathPredicate.Comparison;
import org.citydb.vis.attribute.PathPredicate.Operand;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins how a compiled property path is walked over the exported object
 * model and how step predicates decide.
 * <p>
 * The fixture mirrors the shape the exporter actually produces (checked
 * against a 3DCityDB with real data): a complex attribute is an attribute
 * with child attributes, a measure keeps number and unit on one attribute,
 * boundary surfaces hang off the building as inline feature properties,
 * and addresses as inline address properties. Paths are assembled by hand
 * in the form {@link PathCompiler} emits, so no database is needed.
 * <p>
 * The failure mode guarded throughout is silent: a wrong walk or a
 * mis-evaluated predicate yields an empty or wrong table cell, never an
 * error.
 */
class PathEvaluatorTest {
    private static final Name BUILDING = Name.of("Building", "bldg");
    private static final Name ROOF = Name.of("RoofSurface", "con");
    private static final Name WALL = Name.of("WallSurface", "con");

    // ---- path walk ---------------------------------------------------------

    @Test
    void aJoinedPropertyIsAChildAndAColumnIsReadFromTheObjectReached() {
        Feature building = building();

        // con:height -> con:value -> val_double, as the value shortcut compiles.
        assertEquals(List.of(12.5), evaluate(building,
                child("height"), child("value"), column("val_double")));
        assertEquals(List.of("measured"), evaluate(building,
                child("height"), child("status"), column("val_string")));
        // A path that leaves the tree partway yields nothing rather than
        // falling back to the last level it reached.
        assertEquals(List.of(), evaluate(building,
                child("height"), child("missing"), column("val_string")));
    }

    @Test
    void aLaterColumnStepReselectsOnTheSameObject() {
        // con:height.con:value.core:uom: the unit is a column of the row that
        // also holds the number, so the path stays on the 'value' attribute.
        assertEquals(List.of("m"), evaluate(building(),
                child("height"), child("value"), column("val_double"), column("val_uom")));
    }

    @Test
    void namesMatchWithTheirNamespace() {
        // A generic attribute may reuse the local name of a predefined
        // property; only the namespace tells them apart.
        Feature building = Feature.of(BUILDING)
                .addAttribute(Attribute.of(Name.of("height", "con")).setDoubleValue(12.5))
                .addAttribute(Attribute.of(Name.of("height", "gen")).setStringValue("tall"));

        assertEquals(List.of(12.5), evaluate(building,
                CompiledPath.Step.child(Name.of("height", "con"), null, null), column("val_double")));
        assertEquals(List.of("tall"), evaluate(building,
                CompiledPath.Step.child(Name.of("height", "gen"), null, null), column("val_string")));
    }

    @Test
    void featureAndAddressColumnsAreReadThroughTheirGetters() {
        Feature building = building();

        assertEquals(List.of("BLDG_1"), evaluate(building, column("objectid")));
        assertEquals(List.of("Ebersstr.", "Ebersstr.", "Hauptstr."), evaluate(building,
                child("address"), column("street")));
        // An address without the column contributes nothing.
        assertEquals(List.of("10827", "10827"), evaluate(building, child("address"), column("zip_code")));
    }

    @Test
    void featurePropertiesAreFollowedToTheInlineFeatureAndFilteredByType() {
        Feature building = building();

        assertEquals(List.of("ROOF_1", "WALL_1", "ROOF_2"), evaluate(building,
                child("boundary"), column("objectid")));
        // The type filter merged into the child step, as for
        // core:boundary.con:RoofSurface.core:objectId.
        assertEquals(List.of("ROOF_1", "ROOF_2"), evaluate(building,
                CompiledPath.Step.child(Name.of("boundary"), Set.of(ROOF), null), column("objectid")));
        // The same filter as a step of its own.
        assertEquals(List.of("WALL_1"), evaluate(building,
                child("boundary"), CompiledPath.Step.featureType(Set.of(WALL), null), column("objectid")));
    }

    @Test
    void sameNamedPropertiesAreVisitedInStorageOrderNotInTheOrderTheyWereAttached() {
        // The exporter attaches properties in hash-map order. The PROPERTY
        // ids say what the storage order is; the first value, ALL and a
        // position must follow that, as INDEX() of the CQL2 filters does.
        Attribute function = Attribute.of(Name.of("function"));
        Feature building = Feature.of(BUILDING)
                .addAttribute(storedAs(1008, Attribute.of(Name.of("usage")).setStringValue("third")))
                .addAttribute(storedAs(1006, Attribute.of(Name.of("usage")).setStringValue("first")))
                .addAttribute(storedAs(1007, Attribute.of(Name.of("usage")).setStringValue("second")))
                .addAttribute(function
                        .addProperty(storedAs(2002, Attribute.of(Name.of("code")).setStringValue("b")))
                        .addProperty(storedAs(2001, Attribute.of(Name.of("code")).setStringValue("a"))));
        PathPredicate second = PathPredicate.compare(Operand.index(), Comparison.EQUAL_TO, Operand.literal(2L));

        assertEquals(List.of("first", "second", "third"), evaluate(building,
                child("usage"), column("val_string")));
        assertEquals(List.of("second"), evaluate(building,
                CompiledPath.Step.child(Name.of("usage"), null, second), column("val_string")));
        // The same holds below an attribute.
        assertEquals(List.of("a", "b"), evaluate(building,
                child("function"), child("code"), column("val_string")));
    }

    @Test
    void aTypeFilterOnAChildStepRejectsAnythingThatIsNotAFeature() {
        // gen:note::feature selects generic attributes that hold a feature.
        // An ordinary attribute of that name must not pass as one.
        Feature building = Feature.of(BUILDING)
                .addAttribute(Attribute.of(Name.of("note")).setStringValue("text"))
                .addFeature(FeatureProperty.of(Name.of("note"), Feature.of(ROOF).setObjectId("ROOF_1"),
                        RelationType.CONTAINS));

        List<Object> values = evaluate(building, CompiledPath.Step.child(Name.of("note"), Set.of(ROOF), null));

        assertEquals(1, values.size());
        assertTrue(values.get(0) instanceof Feature);
    }

    @Test
    void aPropertyThatOnlyReferencesItsTargetYieldsNothing() {
        // The referenced feature is not part of this feature's export, so
        // there is no object to continue on — and it must not count either.
        Feature building = Feature.of(BUILDING)
                .addFeature(FeatureProperty.of(Name.of("boundary"), "#ROOF_ELSEWHERE", RelationType.RELATES));

        assertEquals(List.of(), evaluate(building, child("boundary"), column("objectid")));
        assertEquals(List.of(), evaluate(building, child("boundary")));
    }

    @Test
    void aPathEndingOnAnObjectYieldsTheObjectItself() {
        Feature building = building();

        List<Object> roofs = evaluate(building, CompiledPath.Step.child(Name.of("boundary"), Set.of(ROOF), null));

        assertEquals(2, roofs.size(), "sub-features must be countable");
        assertTrue(roofs.get(0) instanceof Feature);
        assertFalse(PathEvaluator.isScalar(roofs.get(0)), "an object is never a cell value");
        assertTrue(PathEvaluator.isScalar("x") && PathEvaluator.isScalar(1L) && PathEvaluator.isScalar(1.5)
                && PathEvaluator.isScalar(OffsetDateTime.now()));
    }

    @Test
    void anUntypedGenericAttributeYieldsWhateverValueItStores() {
        Attribute set = Attribute.of(Name.of("energy"))
                .addProperty(Attribute.of(Name.of("label")).setStringValue("E03"));
        Feature building = Feature.of(BUILDING)
                .addAttribute(Attribute.of(Name.of("storeys")).setIntValue(4L))
                .addAttribute(Attribute.of(Name.of("area")).setDoubleValue(88.5))
                .addAttribute(Attribute.of(Name.of("district")).setStringValue("Mitte"))
                .addAttribute(set);

        assertEquals(List.of(4L), evaluateAutoDetect(building, child("storeys")));
        assertEquals(List.of(88.5), evaluateAutoDetect(building, child("area")));
        assertEquals(List.of("Mitte"), evaluateAutoDetect(building, child("district")));
        // A generic attribute set has no value of its own but does exist.
        assertSame(set, evaluateAutoDetect(building, child("energy")).get(0));
        // With a ::type cast the compiler emits a column step instead; a
        // cast selects the stored type and never converts.
        assertEquals(List.of(), evaluate(building, child("area"), column("val_int")));
    }

    // ---- step predicates ---------------------------------------------------

    @Test
    void aPredicateKeepsOnlyTheObjectsItHoldsFor() {
        // bldg:address[core:houseNumber = '90'].core:street
        PathPredicate isNumber90 = PathPredicate.compare(
                Operand.path(path(column("house_number"))), Comparison.EQUAL_TO, Operand.literal("90"));

        assertEquals(List.of("Ebersstr."), evaluate(building(),
                CompiledPath.Step.child(Name.of("address"), null, isNumber90), column("street")));
    }

    @Test
    void bothConditionsOfOnePredicateMustHoldForTheSameObject() {
        // Street and number are both present among the addresses, but on
        // different ones: no single address satisfies the conjunction.
        PathPredicate predicate = PathPredicate.and(List.of(
                PathPredicate.compare(Operand.path(path(column("street"))), Comparison.EQUAL_TO,
                        Operand.literal("Hauptstr.")),
                PathPredicate.compare(Operand.path(path(column("house_number"))), Comparison.EQUAL_TO,
                        Operand.literal("90"))));

        assertEquals(List.of(), evaluate(building(),
                CompiledPath.Step.child(Name.of("address"), null, predicate), column("street")));
    }

    @Test
    void thePositionCountsWithinTheObjectsOfOneParent() {
        Feature building = building();
        PathPredicate second = PathPredicate.compare(Operand.index(), Comparison.EQUAL_TO, Operand.literal(2L));

        // bldg:address[2]
        assertEquals(List.of("90"), evaluate(building,
                CompiledPath.Step.child(Name.of("address"), null, second), column("house_number")));
        // core:boundary.con:RoofSurface[2] is the second ROOF, not the second
        // boundary (which is the wall) — the reason the compiler merges the
        // type filter into the child step.
        assertEquals(List.of("ROOF_2"), evaluate(building,
                CompiledPath.Step.child(Name.of("boundary"), Set.of(ROOF), second), column("objectid")));
    }

    @Test
    void aPredicateOnTheStartingFeatureDecidesWhetherThePathYieldsAnything() {
        // bldg:Building[con:height > 10].core:objectId for a height of 12.5,
        // then the same with a bound the height does not reach.
        CompiledPath height = path(child("height"), child("value"), column("val_double"));

        assertEquals(List.of("BLDG_1"), evaluate(building(),
                CompiledPath.Step.self(PathPredicate.compare(
                        Operand.path(height), Comparison.GREATER_THAN, Operand.literal(10L))),
                column("objectid")));
        assertEquals(List.of(), evaluate(building(),
                CompiledPath.Step.self(PathPredicate.compare(
                        Operand.path(height), Comparison.GREATER_THAN, Operand.literal(20L))),
                column("objectid")));
    }

    // ---- predicate semantics ----------------------------------------------

    @Test
    void comparisonsOnMultipleValuesAreExistential() {
        // The documented example: a building with functions 1010 and 2000.
        Operand functions = (source, index) -> List.of("1010", "2000");

        assertEquals(true, test(PathPredicate.compare(functions, Comparison.EQUAL_TO, Operand.literal("2000"))));
        assertEquals(true, test(PathPredicate.compare(functions, Comparison.NOT_EQUAL_TO, Operand.literal("1010"))),
                "<> holds as soon as one value differs");
        assertEquals(false, test(PathPredicate.not(
                        PathPredicate.compare(functions, Comparison.EQUAL_TO, Operand.literal("1010")))),
                "NOT excludes a feature that has the value at all");
        assertEquals(true, test(PathPredicate.in(functions, List.of(Operand.literal("1000")), true)));
    }

    @Test
    void aMissingValueMakesAPredicateUnknownAndUnknownNeverSelects() {
        Operand none = (source, index) -> List.of();
        PathPredicate equal = PathPredicate.compare(none, Comparison.EQUAL_TO, Operand.literal("1010"));

        assertNull(test(equal));
        assertNull(test(PathPredicate.compare(none, Comparison.NOT_EQUAL_TO, Operand.literal("1010"))));
        // NOT unknown stays unknown: a building without any function is
        // selected neither by "function = '1010'" nor by its negation.
        assertNull(test(PathPredicate.not(equal)));
        assertNull(test(PathPredicate.like(none, "10%", false)));
        assertNull(test(PathPredicate.like(none, "10%", true)));
        assertNull(test(PathPredicate.in(none, List.of(Operand.literal("1010")), true)));
        assertNull(test(PathPredicate.between(none, Operand.literal(1L), Operand.literal(2L), false)));
        // IS NULL is the one predicate that is never unknown.
        assertEquals(true, test(PathPredicate.isNull(none, false)));
        assertEquals(false, test(PathPredicate.isNull(none, true)));
        assertEquals(false, test(PathPredicate.isNull(Operand.literal("x"), false)));

        // Unknown must not keep an object.
        assertEquals(List.of(), evaluate(building(), CompiledPath.Step.self(PathPredicate.not(equal))));
    }

    @Test
    void andOrFollowThreeValuedLogic() {
        PathPredicate yes = (source, index) -> true;
        PathPredicate no = (source, index) -> false;
        PathPredicate unknown = (source, index) -> null;

        assertEquals(false, test(PathPredicate.and(List.of(unknown, no))), "FALSE dominates AND");
        assertNull(test(PathPredicate.and(List.of(yes, unknown))));
        assertEquals(true, test(PathPredicate.and(List.of(yes, yes))));
        assertEquals(true, test(PathPredicate.or(List.of(unknown, yes))), "TRUE dominates OR");
        assertNull(test(PathPredicate.or(List.of(no, unknown))));
        assertEquals(false, test(PathPredicate.or(List.of(no, no))));
    }

    @Test
    void valuesCompareAcrossTheTypesTheDatabaseMixes() {
        // Integer and floating point.
        assertEquals(true, test(compare(5L, Comparison.EQUAL_TO, 5.0)));
        assertEquals(false, test(compare(5L, Comparison.EQUAL_TO, 5.5)));
        assertEquals(true, test(compare(4.84, Comparison.GREATER_THAN, 4L)));
        // Codes are stored as strings; a numeric literal must still match.
        assertEquals(true, test(compare("1000", Comparison.EQUAL_TO, 1000L)));
        assertEquals(true, test(compare(89L, Comparison.LESS_THAN, "90")));
        assertEquals(false, test(compare("12a", Comparison.EQUAL_TO, 12L)));
        // Strings order lexically, so '100' sorts before '90'.
        assertEquals(true, test(compare("100", Comparison.LESS_THAN, "90")));
        // Timestamps against timestamps and against plain dates.
        OffsetDateTime time = OffsetDateTime.of(2020, 6, 1, 12, 0, 0, 0, ZoneOffset.UTC);
        assertEquals(true, test(compare(time, Comparison.LESS_THAN, time.plusSeconds(1))));
        assertEquals(true, test(compare(time, Comparison.GREATER_THAN, LocalDate.of(2020, 5, 31))));
        assertEquals(true, test(compare(time, Comparison.EQUAL_TO, LocalDate.of(2020, 6, 1))));
    }

    @Test
    void incomparableValuesSatisfyNoComparison() {
        // Neither "equal" nor "not equal": a string is not a timestamp, and
        // an object a path ended on (here a feature) equals nothing.
        OffsetDateTime time = OffsetDateTime.of(2020, 6, 1, 12, 0, 0, 0, ZoneOffset.UTC);
        assertEquals(false, test(compare("2020-06-01", Comparison.EQUAL_TO, time)));
        assertEquals(false, test(compare("2020-06-01", Comparison.NOT_EQUAL_TO, time)));
        assertEquals(false, test(compare(Feature.of(BUILDING), Comparison.EQUAL_TO, "x")));
    }

    @Test
    void likeUsesTheCql2WildcardsAndTreatsEverythingElseLiterally() {
        Operand street = Operand.literal("Kaiser-Str. (Nord)");

        assertEquals(true, test(PathPredicate.like(street, "Kaiser%", false)));
        assertEquals(true, test(PathPredicate.like(street, "%Str. (Nord)", false)));
        assertEquals(true, test(PathPredicate.like(street, "Kaiser_Str%", false)));
        assertEquals(false, test(PathPredicate.like(street, "Kaiser", false)), "LIKE matches the whole value");
        // Regex metacharacters in the pattern are plain characters.
        assertEquals(false, test(PathPredicate.like(street, "Kaiser.Str.*", false)));
        assertEquals(true, test(PathPredicate.like(Operand.literal("100%"), "100\\%", false)),
                "a backslash escapes a wildcard");
        assertEquals(false, test(PathPredicate.like(Operand.literal("1000"), "100\\%", false)));
        assertEquals(true, test(PathPredicate.like(street, "Haupt%", true)));
        assertEquals(false, test(PathPredicate.like(Operand.literal(42L), "4%", false)),
                "LIKE applies to strings only");
    }

    @Test
    void inAndBetweenIncludingTheirNegatedForms() {
        Operand ninety = Operand.literal(90L);

        assertEquals(true, test(PathPredicate.in(ninety, List.of(Operand.literal(89L), Operand.literal("90")), false)));
        assertEquals(false, test(PathPredicate.in(ninety, List.of(Operand.literal(89L)), false)));
        assertEquals(true, test(PathPredicate.in(ninety, List.of(Operand.literal(89L)), true)));
        // BETWEEN includes both bounds.
        assertEquals(true, test(PathPredicate.between(ninety, Operand.literal(90L), Operand.literal(95L), false)));
        assertEquals(true, test(PathPredicate.between(ninety, Operand.literal(80L), Operand.literal(90L), false)));
        assertEquals(false, test(PathPredicate.between(ninety, Operand.literal(91L), Operand.literal(95L), false)));
        assertEquals(true, test(PathPredicate.between(ninety, Operand.literal(91L), Operand.literal(95L), true)));
    }

    // ---- fixtures ----------------------------------------------------------

    /**
     * A building with a complex height attribute, three addresses and three
     * boundary surfaces (roof, wall, roof — attached in that order).
     */
    private static Feature building() {
        return Feature.of(BUILDING)
                .setObjectId("BLDG_1")
                .addAttribute(Attribute.of(Name.of("height"))
                        .addProperty(Attribute.of(Name.of("value")).setDoubleValue(12.5).setUom("m"))
                        .addProperty(Attribute.of(Name.of("status")).setStringValue("measured")))
                .addAddress(address("Ebersstr.", "91", "10827"))
                .addAddress(address("Ebersstr.", "90", "10827"))
                .addAddress(address("Hauptstr.", "136", null))
                .addFeature(boundary(ROOF, "ROOF_1"))
                .addFeature(boundary(WALL, "WALL_1"))
                .addFeature(boundary(ROOF, "ROOF_2"));
    }

    /** Mark an attribute as read from the PROPERTY row with the given id. */
    private static Attribute storedAs(long id, Attribute attribute) {
        return attribute.setDescriptor(PropertyDescriptor.of(id, 1));
    }

    private static AddressProperty address(String street, String houseNumber, String zipCode) {
        return AddressProperty.of(Name.of("address"), Address.newInstance()
                .setStreet(street)
                .setHouseNumber(houseNumber)
                .setZipCode(zipCode));
    }

    private static FeatureProperty boundary(Name featureType, String objectId) {
        return FeatureProperty.of(Name.of("boundary"), Feature.of(featureType).setObjectId(objectId),
                RelationType.CONTAINS);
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

    private static List<Object> evaluate(Feature feature, CompiledPath.Step... steps) {
        return PathEvaluator.evaluate(path(steps), feature);
    }

    private static List<Object> evaluateAutoDetect(Feature feature, CompiledPath.Step... steps) {
        return PathEvaluator.evaluate(new CompiledPath(List.of(steps), true), feature);
    }

    private static PathPredicate compare(Object left, Comparison comparison, Object right) {
        return PathPredicate.compare(Operand.literal(left), comparison, Operand.literal(right));
    }

    /** Evaluate a predicate whose operands do not depend on the candidate object. */
    private static Boolean test(PathPredicate predicate) {
        return predicate.test(Feature.of(BUILDING), 1);
    }
}
