/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.integration;

import org.citydb.database.schema.SchemaMapping;
import org.citydb.model.feature.Feature;
import org.citydb.operation.exporter.ExportOptions;
import org.citydb.operation.exporter.Exporter;
import org.citydb.operation.exporter.options.ImplicitGeometryScope;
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
    /** A city object group that refers to 14 trees. */
    private static final String GROUP_ID = "UUID_f488e8ce-b953-4b35-a3fe-a394fb203868";

    private static final Map<String, Feature> features = new HashMap<>();
    private static SchemaMapping schemaMapping;

    @BeforeAll
    static void exportFeatures() throws Exception {
        schemaMapping = adapter.getSchemaAdapter().getSchemaMapping();
        QueryExecutor executor = QueryExecutor.builder(adapter).build(new Query());
        Exporter exporter = Exporter.newInstance();
        exporter.startSession(adapter, new ExportOptions()
                .setImplicitGeometryScope(ImplicitGeometryScope.TOP_LEVEL_FEATURE));
        try (QueryResult result = executor.executeQuery()) {
            long sequenceId = 1;
            while (result.hasNext()) {
                // Keep only the three features the tests look at: an exported
                // feature holds its geometry and appearance, and this JVM is
                // shared with the export tests that need the heap for atlases.
                Feature feature = exporter.exportFeature(result.getId(), sequenceId++).join();
                String objectId = feature.getObjectId().orElse(null);
                if (BUILDING_ID.equals(objectId) || TREE_ID.equals(objectId) || GROUP_ID.equals(objectId)) {
                    features.put(objectId, feature);
                }
            }
        } finally {
            exporter.closeSession();
        }

        assertNotNull(features.get(BUILDING_ID), "The railway dataset no longer holds " + BUILDING_ID + ".");
        assertNotNull(features.get(TREE_ID), "The railway dataset no longer holds " + TREE_ID + ".");
        assertNotNull(features.get(GROUP_ID), "The railway dataset no longer holds " + GROUP_ID + ".");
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
    void numericAggregatesComputeOverTheValuesOfAPath() {
        // The database IDs of the boundary surfaces are the one numeric value
        // every sub-feature is sure to have. The IDs themselves are not
        // pinned, only how the aggregates relate to each other.
        Map<String, Object> values = extract(BUILDING_ID,
                "N=COUNT(core:boundary.core:id)",
                "LOW=MIN(core:boundary.core:id)",
                "HIGH=max(core:boundary.core:id)",
                "TOTAL=SUM(core:boundary.core:id)",
                "MEAN=AVG(core:boundary.core:id)",
                "NAMES=SUM(core:boundary.core:name)",
                "AREA=MAX(core:boundary.gen:area)");

        long count = (Long) values.get("N");
        long low = (Long) values.get("LOW");
        long high = (Long) values.get("HIGH");
        long total = (Long) values.get("TOTAL");
        double mean = (Double) values.get("MEAN");
        assertEquals(8L, count);
        assertTrue(low > 0 && low < high, values.toString());
        assertTrue(total >= count * low && total <= count * high, values.toString());
        assertEquals((double) total / count, mean, 1e-9);
        // Names are text: nothing to add up, so no value rather than zero.
        assertFalse(values.containsKey("NAMES"));
        // The example of the help text: it resolves as a generic attribute
        // of the boundary surfaces, which this building does not have.
        assertFalse(values.containsKey("AREA"));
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
        // A value must fit a table cell: a geometry does not.
        String cellTypes = "Only boolean, integer, double, string and timestamp values, and arrays of them";
        assertRejected("X=core:envelope", "column 'envelope' of type 'core:Envelope'", cellTypes);
        assertRejected("X=core:lod3ImplicitRepresentation.core:referencePoint",
                "column 'val_implicitgeom_refpoint'", cellTypes);
        assertRejected("X=bldg:address.core:multiPoint", "column 'multi_point'", cellTypes);
        assertRejected("X=core:appearance.app:surfaceData.app:GeoreferencedTexture.app:referencePoint",
                "column 'gt_reference_point'", cellTypes);
        assertRejected("X=core:lod3ImplicitRepresentation.core:relativeGeometry", "is a geometry");
        // Values that do not arrive as they are stored: the matrix of an
        // implicit geometry is rewritten for the target reference system.
        assertRejected("X=core:lod3ImplicitRepresentation.core:transformationMatrix",
                "column 'val_array', which cannot be used");
        assertRejected("X=core:appearance.app:isGlobal", "column 'is_global', which cannot be used");
        assertRejected("X=core:appearance.app:surfaceData.app:ParameterizedTexture.app:imageURI",
                "column 'image_uri', which cannot be used");
        assertRejected("X=core:lod3ImplicitRepresentation.core:libraryObject",
                "column 'reference_to_library', which cannot be used");
        // A path that ends on an object has no value to write; only
        // COUNT() makes a column of it.
        String noValue = "does not end on a value";
        assertRejected("X=core:boundary", noValue, "wrap it in COUNT()");
        assertRejected("X=FIRST(core:boundary.con:RoofSurface)", noValue);
        assertRejected("X=bldg:address", noValue);
        assertRejected("X=core:appearance", noValue);
        assertRejected("X=core:appearance.app:surfaceData.app:X3DMaterial", noValue);
        assertRejected("X=core:lod3ImplicitRepresentation", noValue);
        assertRejected("X=core:boundary.core:AbstractThematicSurface.core:lod3MultiSurface", noValue);
        assertRejected("X=con:elevation", noValue);
        assertRejected("X=core:externalReference", noValue);
        assertRejected("X=grp:groupMember", noValue);
        assertRejected("X=grp:groupMember.grp:groupMember", noValue);
        assertRejected("X=gen:shape::feature", noValue);
        assertRejected("X=gen:shape::geometry", noValue);
        // Of a feature that is only referenced nothing but the object id
        // is known, not even its type.
        String onlyObjectId = "Only its core:objectId can be selected";
        assertRejected("X=grp:groupMember.grp:groupMember.core:name", onlyObjectId);
        assertRejected("X=core:generalizesTo.core:identifier", onlyObjectId);
        assertRejected("X=core:generalizesTo.gen:anything", onlyObjectId);
        assertRejected("X=core:generalizesTo[core:name = 'x'].core:objectId", onlyObjectId);
        assertRejected("X=core:relatedTo.core:relatedTo.core:appearance.app:theme", onlyObjectId);
        assertRejected("X=grp:groupMember.grp:groupMember.veg:SolitaryVegetationObject.core:objectId",
                "its type is not known; remove the type step");
        // A property of one kind of surface data needs that kind as a step.
        assertRejected("X=core:appearance.app:surfaceData.app:diffuseColor", unresolved);
        assertRejected("X=core:boundary[S_INTERSECTS(core:envelope, BBOX(0,0,1,1))].core:name", "not supported");
        assertRejected("X=core:boundary[-core:area < 5].core:name", "a negated property");
        assertRejected("X=core:name::int", unresolved, "Type casts are only allowed for generic attributes");
        IllegalArgumentException duplicate = assertThrows(IllegalArgumentException.class,
                () -> AttributeProjection.parse(List.of("X=core:name", "X=core:objectId"), schemaMapping));
        assertTrue(duplicate.getMessage().startsWith("--attributes[1]: duplicate output column 'X'"),
                duplicate.getMessage());
    }

    @Test
    void aPathThatEndsOnAnObjectIsAcceptedInsideCountOnly() {
        Map<String, Object> values = extract(BUILDING_ID,
                "BOUNDARIES=COUNT(core:boundary)",
                "ADDRESSES=count(bldg:address)",
                "ELEVATIONS=COUNT(con:elevation)",
                "GENERIC_FEATURES=COUNT(gen:shape::feature)",
                "GENERIC_GEOMETRIES=COUNT(gen:shape::geometry)",
                // A complex attribute with a value resolves to it, and a
                // generic attribute without a cast yields what it stores.
                "HEIGHT=con:height",
                "GENERIC=gen:shape");

        assertEquals(8L, values.get("BOUNDARIES"));
        assertEquals(0L, values.get("ADDRESSES"));
        assertEquals(0L, values.get("ELEVATIONS"));
        assertEquals(0L, values.get("GENERIC_FEATURES"));
        assertEquals(0L, values.get("GENERIC_GEOMETRIES"));
        assertFalse(values.containsKey("HEIGHT"));
        assertFalse(values.containsKey("GENERIC"));
    }

    @Test
    void arraysOfAttributesAreAccepted() {
        // The railway dataset stores none, so this pins that the paths are
        // accepted and stay empty; their text form is pinned by the unit tests.
        Map<String, Object> values = extract(BUILDING_ID,
                "HEIGHTS=bldg:storeyHeightsAboveGround",
                "HEIGHTS_UOM=bldg:storeyHeightsAboveGround.core:uom",
                "ELEVATION=con:elevation.con:elevationValue");

        assertTrue(values.isEmpty(), values.toString());
    }

    @Test
    void aFeatureThatIsOnlyReferencedYieldsItsObjectId() {
        Map<String, Object> group = extract(GROUP_ID,
                "NAME=core:name",
                "ROLES=COUNT(grp:groupMember)",
                "MEMBERS=COUNT(grp:groupMember.grp:groupMember)",
                "FIRST_MEMBER=FIRST(grp:groupMember.grp:groupMember.core:objectId)",
                "LAST_MEMBER=LAST(grp:groupMember.grp:groupMember.core:AbstractCityObject.core:objectId)",
                "THE_TREE=COUNT(grp:groupMember.grp:groupMember[core:objectId = '" + TREE_ID + "'])",
                "NOT_A_MEMBER=COUNT(grp:groupMember.grp:groupMember[core:objectId = '" + BUILDING_ID + "'])",
                "MEMBER_IDS=grp:groupMember.grp:groupMember.core:objectId",
                "GENERALIZES=COUNT(core:generalizesTo)");

        assertEquals("Forest KIT", group.get("NAME"));
        assertEquals(14L, group.get("ROLES"));
        assertEquals(14L, group.get("MEMBERS"));
        assertEquals("GMLID_SO0200811_525_4986", group.get("FIRST_MEMBER"));
        // The declared target written out as a type step filters nothing.
        assertEquals("GMLID_SO086970_1053_8814", group.get("LAST_MEMBER"));
        assertEquals(0L, group.get("NOT_A_MEMBER"));
        assertEquals(14, ((String) group.get("MEMBER_IDS")).split("; ").length);
        assertEquals(0L, group.get("GENERALIZES"));
        assertEquals((long) (((String) group.get("MEMBER_IDS")).contains(TREE_ID) ? 1 : 0), group.get("THE_TREE"));
    }

    @Test
    void appearancesAndTheirSurfaceDataAreResolved() {
        Map<String, Object> values = extract(BUILDING_ID,
                "THEME=FIRST(core:appearance.app:theme)",
                "THEME_TYPED=FIRST(core:appearance.app:Appearance.app:theme)",
                "APPEARANCES=COUNT(core:appearance)",
                "VISUAL=COUNT(core:appearance[app:theme = 'visual'])",
                "OTHER=COUNT(core:appearance[app:theme = 'other'])",
                "SURFACE_DATA=COUNT(core:appearance.app:surfaceData)",
                "MATERIALS=COUNT(core:appearance.app:surfaceData.app:X3DMaterial)",
                "TEXTURES=COUNT(core:appearance.app:surfaceData.app:AbstractTexture)",
                "PARAMETERIZED=COUNT(core:appearance.app:surfaceData.app:ParameterizedTexture)",
                "COLOR=FIRST(core:appearance.app:surfaceData.app:X3DMaterial.app:diffuseColor)",
                "WRAP=FIRST(core:appearance.app:surfaceData.app:ParameterizedTexture.app:wrapMode)",
                "BORDER=FIRST(core:appearance.app:surfaceData.app:AbstractTexture.app:borderColor)",
                "WRAPPED=COUNT(core:appearance.app:surfaceData.app:AbstractTexture[app:wrapMode = 'wrap'])",
                "SD_ID=FIRST(core:appearance.app:surfaceData.core:objectId)");

        // The building's own appearances; those of its boundary surfaces
        // belong to the sub-features.
        assertEquals("visual", values.get("THEME"));
        assertEquals("visual", values.get("THEME_TYPED"));
        assertEquals(4L, values.get("APPEARANCES"));
        assertEquals(4L, values.get("VISUAL"));
        assertEquals(0L, values.get("OTHER"));
        assertEquals(4L, values.get("SURFACE_DATA"));
        assertEquals(0L, values.get("MATERIALS"));
        // An abstract supertype as type step keeps every kind of texture.
        assertEquals(4L, values.get("TEXTURES"));
        assertEquals(4L, values.get("PARAMETERIZED"));
        assertEquals(4L, values.get("WRAPPED"));
        assertFalse(values.containsKey("COLOR"), "a texture has no material columns");
        assertEquals("wrap", values.get("WRAP"));
        // Colors are written as #RRGGBBAA however they are stored.
        assertEquals("#000000FF", values.get("BORDER"));
        assertTrue(values.get("SD_ID") instanceof String, values.toString());
    }

    @Test
    void geometryPropertiesAreCountedAndYieldTheirLod() {
        Map<String, Object> building = extract(BUILDING_ID,
                "LOD=FIRST(core:boundary.core:AbstractThematicSurface.core:lod3MultiSurface.core:lod)",
                "SURFACES=COUNT(core:boundary.core:AbstractThematicSurface.core:lod3MultiSurface)",
                "LOD2=COUNT(core:boundary.core:AbstractThematicSurface.core:lod2MultiSurface)",
                "BOUNDARIES=COUNT(core:boundary)");

        assertEquals("3", building.get("LOD"));
        assertEquals(8L, building.get("BOUNDARIES"));
        assertEquals(8L, building.get("SURFACES"));
        assertEquals(0L, building.get("LOD2"));
    }

    @Test
    void implicitGeometriesAreReadThroughTheirProperty() {
        Map<String, Object> tree = extract(TREE_ID,
                "IMPLICIT=COUNT(core:lod3ImplicitRepresentation)",
                "LOD=core:lod3ImplicitRepresentation.core:lod",
                "PROTOTYPE=core:lod3ImplicitRepresentation.core:objectId",
                "PROTOTYPE_TYPED=core:lod3ImplicitRepresentation.core:ImplicitGeometry.core:objectId",
                "MIME=core:lod3ImplicitRepresentation.core:mimeType",
                "APPEARANCES=COUNT(core:lod3ImplicitRepresentation.core:appearance)",
                "THEME=FIRST(core:lod3ImplicitRepresentation.core:appearance.app:theme)",
                "COLOR=FIRST(core:lod3ImplicitRepresentation.core:appearance.app:surfaceData" +
                        ".app:X3DMaterial.app:diffuseColor)",
                "GENERIC=COUNT(gen:shape::implicitGeometry)");

        assertEquals(1L, tree.get("IMPLICIT"));
        assertEquals("3", tree.get("LOD"));
        // The prototype is reached through the property; it is inline
        // because the features are exported the way vis-export does.
        assertEquals("Mult_SO043561_5693_194007", tree.get("PROTOTYPE"));
        assertEquals("Mult_SO043561_5693_194007", tree.get("PROTOTYPE_TYPED"));
        assertFalse(tree.containsKey("MIME"), "the prototypes of the railway dataset are stored geometries");
        assertEquals(2L, tree.get("APPEARANCES"));
        assertEquals("visual", tree.get("THEME"));
        assertEquals("#7F6E4CFF", tree.get("COLOR"));
        assertEquals(0L, tree.get("GENERIC"));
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
