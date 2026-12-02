/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.integration;

import org.citydb.database.schema.SchemaMapping;
import org.citydb.model.feature.Feature;
import org.citydb.operation.exporter.ExportOptions;
import org.citydb.operation.exporter.Exporter;
import org.citydb.query.Query;
import org.citydb.query.executor.QueryExecutor;
import org.citydb.query.executor.QueryResult;
import org.citydb.vis.VisExportException;
import org.citydb.vis.attribute.AttributeEncoder;
import org.citydb.vis.attribute.AttributeProjection;
import org.citydb.vis.options.Tiles3DFormatOptions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the {@code --attributes} mappings end to end against a real
 * database: the text is parsed as a CQL2 property reference, resolved
 * against the schema mapping, compiled per feature type and evaluated on
 * features the exporter actually produced.
 * <p>
 * This is the only place the schema-dependent half is exercised — a
 * schema mapping cannot be built without a database — so it carries what
 * the unit tests cannot: that the compiled steps match the shape of the
 * exported object model (which properties are child attributes, which are
 * columns of the same row, how sub-features and their types appear).
 * A mismatch there is silent; the export succeeds with empty columns.
 * <p>
 * The expected values belong to the railway test dataset.
 */
class AttributeProjectionRailwaySceneIT extends AbstractRailwaySceneExportIT {
    /** A building with 5 wall, 2 roof and 1 ground surface and 52 installations. */
    private static final String BUILDING_ID = "GMLID_BUI130363_1235_6047";
    private static final String TREE_ID = "GMLID_SO0321978_1466_7441";

    private static final Map<String, Feature> features = new HashMap<>();
    private static SchemaMapping schemaMapping;

    @BeforeAll
    static void exportFeatures() throws Exception {
        schemaMapping = adapter.getSchemaAdapter().getSchemaMapping();
        QueryExecutor executor = QueryExecutor.builder(adapter).build(new Query());
        Exporter exporter = Exporter.newInstance();
        exporter.startSession(adapter, new ExportOptions());
        try (QueryResult result = executor.executeQuery()) {
            long sequenceId = 1;
            while (result.hasNext()) {
                // Keep only the two features the tests look at: an exported
                // feature holds its geometry and appearance, and this JVM is
                // shared with the export tests that need the heap for atlases.
                Feature feature = exporter.exportFeature(result.getId(), sequenceId++).join();
                String objectId = feature.getObjectId().orElse(null);
                if (BUILDING_ID.equals(objectId) || TREE_ID.equals(objectId)) {
                    features.put(objectId, feature);
                }
            }
        } finally {
            exporter.closeSession();
        }

        assertNotNull(features.get(BUILDING_ID), "The railway dataset no longer holds " + BUILDING_ID + ".");
        assertNotNull(features.get(TREE_ID), "The railway dataset no longer holds " + TREE_ID + ".");
    }

    @AfterAll
    static void releaseFeatures() {
        features.clear();
        schemaMapping = null;
    }

    @Test
    void featureColumnsAndSimpleAttributesAreResolved() {
        Map<String, Object> values = extract(BUILDING_ID,
                "ID=core:objectId",
                "NAME=core:name",
                "DESCRIPTION=core:description",
                "WATER=core:relativeToWater",
                "CREATED=core:creationDate");

        assertEquals(BUILDING_ID, values.get("ID"));
        // The database IDs come from the descriptor the exporter attaches.
        Map<String, Object> ids = extract(BUILDING_ID, "DB_ID=core:id", "CLASS_ID=core:objectClassId");
        assertTrue(ids.get("DB_ID") instanceof Long && (Long) ids.get("DB_ID") > 0, ids.toString());
        assertEquals((long) schemaMapping.getFeatureType(features.get(BUILDING_ID).getFeatureType()).getId(),
                ids.get("CLASS_ID"));
        assertEquals("Boatshouse KIT/KHH-1", values.get("NAME"));
        assertEquals("Simple Boathouse on the lake side", values.get("DESCRIPTION"));
        assertEquals("entirelyAboveWaterSurface", values.get("WATER"));
        assertTrue(values.get("CREATED") instanceof String, "timestamps are written as ISO-8601 text");
    }

    @Test
    void pathsEnterSubFeaturesAndFilterThemByType() {
        Map<String, Object> values = extract(BUILDING_ID,
                "BOUNDARIES=COUNT(core:boundary)",
                "WALLS=COUNT(core:boundary.con:WallSurface)",
                "ROOFS=COUNT(core:boundary.con:RoofSurface)",
                "GROUND=core:boundary.con:GroundSurface.core:name",
                "ROOF_NAMES=core:boundary.con:RoofSurface.core:name",
                "ROOF_NAMES_ALL=ALL(core:boundary.con:RoofSurface.core:name)",
                "FIRST_ROOF=FIRST(core:boundary.con:RoofSurface.core:name)",
                "LAST_ROOF=last(core:boundary.con:RoofSurface.core:name)",
                "THEMATIC=COUNT(core:boundary.core:AbstractThematicSurface)",
                "INSTALLATIONS=COUNT(bldg:buildingInstallation)");

        assertEquals(8L, values.get("BOUNDARIES"));
        assertEquals(5L, values.get("WALLS"));
        assertEquals(2L, values.get("ROOFS"));
        assertEquals("Ground 1", values.get("GROUND"));
        // Without an aggregate every value is written; ALL() says the same.
        assertEquals("Roof 1; Roof 2", values.get("ROOF_NAMES"));
        assertEquals("Roof 1; Roof 2", values.get("ROOF_NAMES_ALL"));
        assertEquals("Roof 1", values.get("FIRST_ROOF"));
        assertEquals("Roof 2", values.get("LAST_ROOF"), "aggregate names ignore case");
        // An abstract supertype as type step keeps every subtype.
        assertEquals(8L, values.get("THEMATIC"));
        assertEquals(52L, values.get("INSTALLATIONS"));
    }

    @Test
    void stepPredicatesFilterAndThePositionCountsWithinOneType() {
        Map<String, Object> values = extract(BUILDING_ID,
                "ROOF_1=core:boundary.con:RoofSurface[core:name = 'Roof 1'].core:name",
                "SECOND_ROOF=core:boundary.con:RoofSurface[2].core:name",
                "THIRD_ROOF=core:boundary.con:RoofSurface[3].core:name",
                "WALLS_LIKE=COUNT(core:boundary[core:name LIKE 'Wall%'])",
                "NOT_WALLS=COUNT(core:boundary[NOT core:name LIKE 'Wall%'])",
                "COLUMNS=COUNT(bldg:buildingInstallation[bldg:function = '1070' AND core:name LIKE 'Column%'])",
                "COLUMNS_NUMERIC=COUNT(bldg:buildingInstallation[bldg:function = 1070 AND core:name LIKE 'Column%'])",
                "SELF=bldg:Building[core:name LIKE 'Boatshouse%'].core:objectId",
                "NOT_SELF=bldg:Building[core:name LIKE 'Castle%'].core:objectId");

        assertEquals("Roof 1", values.get("ROOF_1"));
        // The second ROOF surface, not the second boundary of any type.
        assertEquals("Roof 2", values.get("SECOND_ROOF"));
        assertFalse(values.containsKey("THIRD_ROOF"));
        assertEquals(5L, values.get("WALLS_LIKE"));
        assertEquals(3L, values.get("NOT_WALLS"));
        assertTrue((Long) values.get("COLUMNS") > 0, "expected column installations: " + values);
        assertEquals(values.get("COLUMNS"), values.get("COLUMNS_NUMERIC"),
                "a numeric literal must match a code stored as text");
        assertEquals(BUILDING_ID, values.get("SELF"));
        assertFalse(values.containsKey("NOT_SELF"));
    }

    @Test
    void aMappingStaysEmptyForFeatureTypesItDoesNotApplyTo() {
        List<String> mappings = List.of(
                "NAME=core:name",
                "SPECIES=veg:species",
                "INSTALLATIONS=COUNT(bldg:buildingInstallation)");

        Map<String, Object> tree = extract(TREE_ID, mappings.toArray(String[]::new));
        Map<String, Object> building = extract(BUILDING_ID, mappings.toArray(String[]::new));

        assertEquals("Forest tree 4", tree.get("NAME"));
        assertEquals("1800", tree.get("SPECIES"));
        // Not "0 installations": a tree has no such property at all.
        assertFalse(tree.containsKey("INSTALLATIONS"));
        assertEquals("Boatshouse KIT/KHH-1", building.get("NAME"));
        assertFalse(building.containsKey("SPECIES"));
        assertEquals(52L, building.get("INSTALLATIONS"));
    }

    @Test
    void unprefixedNamesResolveLikeInAFilter() {
        Map<String, Object> values = extract(TREE_ID, "NAME=name", "SPECIES=species");

        assertEquals("Forest tree 4", values.get("NAME"));
        assertEquals("1800", values.get("SPECIES"));
    }

    @Test
    void anUnprefixedNameThatMatchesNothingIsSilentlyAGenericAttribute() {
        // Documented behaviour of the property references, and the reason
        // the help text recommends namespace prefixes: the typo is accepted
        // and the column simply stays empty.
        Map<String, Object> values = extract(BUILDING_ID, "TYPO=naem");

        assertTrue(values.isEmpty());
    }

    @Test
    void pathsThatCannotBeEvaluatedAreRejectedWhenTheProjectionIsBuilt() {
        // A prefixed typo, an undefined namespace alias and a cast on a
        // predefined property all resolve for no feature type.
        String unresolved = "the property path cannot be resolved for any feature type";
        assertRejected("X=core:naem", "--attributes[0]: 'core:naem': " + unresolved,
                "for example: 'core:naem' is not a valid child of");
        assertRejected("X=core:boundary.con:RoofSurface.core:naem", unresolved);
        // The builder's own reason is passed on, which tells these apart.
        assertRejected("X=foo:name", unresolved, "The namespace prefix 'foo' of 'foo:name' is undefined");
        assertRejected("X=gen:storeys::foo", unresolved, "Type cast '::foo' is not supported");
        assertRejected("X=core:envelope", "column 'envelope'");
        assertRejected("X=core:lod3MultiSurface", "geometry");
        assertRejected("X=gen:shape::geometry", "geometry");
        assertRejected("X=gen:shape::implicitGeometry", "implicit geometry");
        assertRejected("X=core:appearance.app:theme", "only features, addresses and attributes are supported");
        assertRejected("X=core:boundary[S_INTERSECTS(core:envelope, BBOX(0,0,1,1))].core:name", "not supported");
        assertRejected("X=core:boundary[-core:area < 5].core:name", "a negated property");
        assertRejected("X=core:name::int", unresolved, "Type casts are only allowed for generic attributes");
        IllegalArgumentException duplicate = assertThrows(IllegalArgumentException.class,
                () -> AttributeProjection.parse(List.of("X=core:name", "X=core:objectId"), schemaMapping));
        assertTrue(duplicate.getMessage().startsWith("--attributes[1]: duplicate output column 'X'"),
                duplicate.getMessage());
    }

    @Test
    void formatOptionsBuildTheProjectionInDeclarationOrderAndRebuildOnChange() throws VisExportException {
        Tiles3DFormatOptions options = new Tiles3DFormatOptions();
        options.setAttributes(List.of("NAME=core:name", "ID=core:objectId"));

        options.buildAttributeProjection(schemaMapping);
        options.buildAttributeProjection(schemaMapping);
        assertEquals(List.of("NAME", "ID"), options.getAttributeProjection().declaredOutputColumns());

        // CLI > config: the controller overwrites the raw list, then rebuilds.
        options.setAttributes(List.of("A=core:description"));
        options.buildAttributeProjection(schemaMapping);
        assertEquals(List.of("A"), options.getAttributeProjection().declaredOutputColumns());

        // A failed rebuild surfaces in the vis exception model with the
        // parser's reason unchanged.
        options.setAttributes(List.of("A=core:naem"));
        VisExportException e = assertThrows(VisExportException.class,
                () -> options.buildAttributeProjection(schemaMapping));
        assertEquals(e.getCause().getMessage(), e.getMessage());
    }

    private static Map<String, Object> extract(String objectId, String... mappings) {
        AttributeEncoder encoder = new AttributeEncoder();
        encoder.setProjection(AttributeProjection.parse(List.of(mappings), schemaMapping));
        return encoder.extractAttributes(features.get(objectId));
    }

    private static void assertRejected(String mapping, String... expectedFragments) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> AttributeProjection.parse(List.of(mapping), schemaMapping));
        for (String fragment : expectedFragments) {
            assertTrue(e.getMessage().contains(fragment), "expected '" + fragment + "' in: " + e.getMessage());
        }
    }
}
