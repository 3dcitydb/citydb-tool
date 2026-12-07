/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.encoder.tiles3d.v1_1;

import org.citydb.core.json.Json;
import org.citydb.vis.model.AttrField;
import org.citydb.vis.model.AttrType;
import org.citydb.vis.model.tiles3d.TileContentRef;
import org.citydb.vis.model.tiles3d.TileSpec;
import org.citydb.vis.scene.BoundingVolume;
import org.citydb.vis.util.GeoTransform;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins how version-neutral tile descriptions are written as 3D Tiles 1.1
 * tileset JSON: {@code tileset.json} with the metadata schema and a single
 * child referencing {@code subtrees/0.json}, subtree files at tree-shaped
 * paths, {@code ../}-prefixed GLB URIs, {@code region} bounding volumes in
 * radians, refine REPLACE, and the ENU-to-ECEF {@code transform} on anchored
 * tiles only.
 */
class Tileset11EmitterTest {
    private static final BoundingVolume CELL_BOX =
            BoundingVolume.ofBoundingBox(8.0, 48.0, 0.0, 8.5, 48.5, 50.0);
    private static final BoundingVolume OTHER_BOX =
            BoundingVolume.ofBoundingBox(8.5, 48.5, 0.0, 9.0, 49.0, 50.0);
    private static final BoundingVolume AGG_BOX =
            BoundingVolume.ofBoundingBox(8.0, 48.0, 0.0, 9.0, 49.0, 50.0);
    private static final double[] LEAF_ANCHOR = {8.25, 48.25, 25.0};
    private static final double[] SPLIT_ANCHOR = {8.75, 48.75, 25.0};

    private final Tileset11Emitter emitter = new Tileset11Emitter();

    @Test
    void entryTilesetReferencesAggregationSubtree(@TempDir Path tempDir) throws IOException {
        TileSpec aggRef = new TileSpec(AGG_BOX, 70.0,
                TileContentRef.subTileset(new int[]{0}), null, List.of());
        TileSpec root = new TileSpec(
                BoundingVolume.ofBoundingBox(8.0, 48.0, 0.0, 9.0, 49.0, 100.0),
                240.0, null, null, List.of(aggRef));

        emitter.writeEntryTileset(tempDir, root,
                List.of(new AttrField("NAME", AttrType.STRING)));

        assertEquals("tileset.json", emitter.entryFileName());
        JsonNode tileset = Json.readObject(Files.readString(tempDir.resolve("tileset.json")));
        assertEquals("1.1", tileset.get("asset").path("version").asString(null));
        assertEquals(240.0, tileset.path("geometricError").asDouble(0));
        assertNotNull(tileset.get("schema").get("classes").get("feature")
                .get("properties").get("NAME"));

        JsonNode rootTile = tileset.get("root");
        assertEquals("REPLACE", rootTile.path("refine").asString(null));
        assertEquals(240.0, rootTile.path("geometricError").asDouble(0));
        assertNull(rootTile.get("transform"), "the root tile stays identity");
        assertNull(rootTile.get("content"));

        // region = [west, south, east, north, minHeight, maxHeight], radians.
        JsonNode region = rootTile.get("boundingVolume").get("region");
        assertEquals(6, region.size());
        assertEquals(Math.toRadians(8.0), region.path(0).asDouble(0), 1e-15);
        assertEquals(Math.toRadians(48.0), region.path(1).asDouble(0), 1e-15);
        assertEquals(Math.toRadians(9.0), region.path(2).asDouble(0), 1e-15);
        assertEquals(Math.toRadians(49.0), region.path(3).asDouble(0), 1e-15);
        assertEquals(0.0, region.path(4).asDouble(-1));
        assertEquals(100.0, region.path(5).asDouble(0));

        JsonNode children = rootTile.get("children");
        assertEquals(1, children.size());
        JsonNode child = children.get(0);
        assertEquals("subtrees/0.json", child.get("content").path("uri").asString(null));
        assertEquals(70.0, child.path("geometricError").asDouble(0));
        assertNull(child.get("refine"), "the child inherits the root's refine");
        assertNull(child.get("children"));
    }

    @Test
    void subtreeFilesMirrorTheTilePath(@TempDir Path tempDir) throws IOException {
        Path subtreesDir = tempDir.resolve("subtrees");
        emitter.writeSubTileset(subtreesDir, new int[]{0}, aggTile());
        emitter.writeSubTileset(subtreesDir, new int[]{0, 1}, splitTile());

        assertTrue(Files.isRegularFile(subtreesDir.resolve("0.json")));
        assertTrue(Files.isRegularFile(subtreesDir.resolve("0").resolve("1.json")));
    }

    @Test
    void meshLeavesAreInlinedWithUpNavigatingGlbUris(@TempDir Path tempDir) throws IOException {
        Path subtreesDir = tempDir.resolve("subtrees");
        emitter.writeSubTileset(subtreesDir, new int[]{0}, aggTile());
        emitter.writeSubTileset(subtreesDir, new int[]{0, 1}, splitTile());

        // subtrees/0.json: aggRoot inline, leafCell inline with GLB one level
        // up, splitCell as external ref.
        JsonNode aggTileset = Json.readObject(
                Files.readString(subtreesDir.resolve("0.json")));
        assertEquals("1.1", aggTileset.get("asset").path("version").asString(null));
        assertEquals(70.0, aggTileset.path("geometricError").asDouble(0));
        assertNull(aggTileset.get("schema"), "only the entry tileset carries the schema");

        JsonNode aggTile = aggTileset.get("root");
        assertEquals("REPLACE", aggTile.path("refine").asString(null));
        assertEquals(70.0, aggTile.path("geometricError").asDouble(0));
        assertNull(aggTile.get("content"));
        JsonNode aggChildren = aggTile.get("children");
        assertEquals(2, aggChildren.size());

        JsonNode leafTile = aggChildren.get(0);
        assertEquals("../tiles/0/0.glb", leafTile.get("content").path("uri").asString(null));
        assertEquals(0.0, leafTile.path("geometricError").asDouble(-1),
                "mesh leaves must carry geometricError 0");
        assertEquals("REPLACE", leafTile.path("refine").asString(null));
        assertNull(leafTile.get("children"));

        JsonNode splitRef = aggChildren.get(1);
        assertEquals("0/1.json", splitRef.get("content").path("uri").asString(null));
        assertEquals("REPLACE", splitRef.path("refine").asString(null));
        assertEquals(35.0, splitRef.path("geometricError").asDouble(0));
        assertNull(splitRef.get("children"),
                "external refs must not inline the subtree's children");

        // subtrees/0/1.json: splitCell inline with its own GLB and its two
        // mesh leaves, GLB URIs navigating two levels up.
        JsonNode splitTileset = Json.readObject(
                Files.readString(subtreesDir.resolve("0").resolve("1.json")));
        JsonNode splitRoot = splitTileset.get("root");
        assertEquals(35.0, splitRoot.path("geometricError").asDouble(0));
        assertEquals("../../tiles/0/1.glb",
                splitRoot.get("content").path("uri").asString(null));
        JsonNode splitChildren = splitRoot.get("children");
        assertEquals(2, splitChildren.size());
        assertEquals("../../tiles/0/1/0.glb",
                splitChildren.get(0).get("content").path("uri").asString(null));
        assertEquals("../../tiles/0/1/1.glb",
                splitChildren.get(1).get("content").path("uri").asString(null));
    }

    @Test
    void anchoredTilesCarryTheEnuToEcefTransform(@TempDir Path tempDir) throws IOException {
        Path subtreesDir = tempDir.resolve("subtrees");
        emitter.writeSubTileset(subtreesDir, new int[]{0}, aggTile());
        emitter.writeSubTileset(subtreesDir, new int[]{0, 1}, splitTile());

        JsonNode aggTile = Json.readObject(
                Files.readString(subtreesDir.resolve("0.json"))).get("root");
        assertNull(aggTile.get("transform"));
        JsonNode aggChildren = aggTile.get("children");

        // Inline leaf cell carries the transform of its anchor: column-major
        // ENU-to-ECEF, pure rotation plus the anchor's ECEF position.
        assertMatrix(GeoTransform.enuToEcefMatrix(LEAF_ANCHOR), aggChildren.get(0).get("transform"));

        // External-ref view of the split cell must stay identity (absent):
        // the transform is applied inside the referenced subtree file instead.
        assertNull(aggChildren.get(1).get("transform"),
                "transform on the external ref would be applied twice");
        JsonNode splitRoot = Json.readObject(
                Files.readString(subtreesDir.resolve("0").resolve("1.json"))).get("root");
        assertMatrix(GeoTransform.enuToEcefMatrix(SPLIT_ANCHOR), splitRoot.get("transform"));
        assertNull(splitRoot.get("children").get(0).get("transform"),
                "descendants inherit the cell root's transform");
    }

    @Test
    void tileWithoutBoundsGetsAZeroRegion(@TempDir Path tempDir) throws IOException {
        TileSpec noBounds = new TileSpec(null, 0.0, null, null, List.of());
        TileSpec root = new TileSpec(CELL_BOX, 35.0, null, null, List.of(noBounds));
        emitter.writeSubTileset(tempDir, new int[]{0}, root);

        JsonNode region = Json.readObject(Files.readString(tempDir.resolve("0.json")))
                .get("root").get("children").get(0).get("boundingVolume").get("region");
        assertEquals(6, region.size());
        for (int i = 0; i < 6; i++) {
            assertEquals(0.0, region.path(i).asDouble(-1));
        }
    }

    // ---- fixture -----------------------------------------------------------

    // Subtree [0]: aggregation root with an inline leaf cell [0,0] and an
    // external ref to the split cell [0,1].
    private static TileSpec aggTile() {
        TileSpec leafCell = new TileSpec(CELL_BOX, 0.0,
                TileContentRef.glb(new int[]{0, 0}), LEAF_ANCHOR, List.of());
        TileSpec splitRef = new TileSpec(OTHER_BOX, 35.0,
                TileContentRef.subTileset(new int[]{0, 1}), null, List.of());
        return new TileSpec(AGG_BOX, 70.0, null, null, List.of(leafCell, splitRef));
    }

    // Subtree [0,1]: anchored cell root with its own GLB (LOD preview) and
    // two mesh leaves.
    private static TileSpec splitTile() {
        TileSpec texChild = new TileSpec(OTHER_BOX, 0.0,
                TileContentRef.glb(new int[]{0, 1, 0}), null, List.of());
        TileSpec untexChild = new TileSpec(OTHER_BOX, 0.0,
                TileContentRef.glb(new int[]{0, 1, 1}), null, List.of());
        return new TileSpec(OTHER_BOX, 35.0, TileContentRef.glb(new int[]{0, 1}),
                SPLIT_ANCHOR, List.of(texChild, untexChild));
    }

    private static void assertMatrix(double[] expected, JsonNode actual) {
        assertNotNull(actual);
        assertEquals(16, actual.size());
        for (int i = 0; i < 16; i++) {
            assertEquals(expected[i], actual.path(i).asDouble(Double.NaN), "matrix element " + i);
        }
    }
}
