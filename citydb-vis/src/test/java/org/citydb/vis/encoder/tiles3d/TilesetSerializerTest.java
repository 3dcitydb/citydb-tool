/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.encoder.tiles3d;

import org.citydb.vis.model.AttrField;
import org.citydb.vis.model.AttrType;
import org.citydb.vis.model.tiles3d.TileContentRef;
import org.citydb.vis.model.tiles3d.TileSpec;
import org.citydb.vis.scene.BoundingVolume;
import org.citydb.vis.scene.SceneNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the per-level tileset split the Cesium runtime navigates blindly, on
 * the version-neutral descriptions handed to the {@link TilesetEmitter}:
 * every node with children becomes its own subtree file (uniform two-level
 * shape), childless mesh leaves stay inline and reference their GLB, leaves
 * carry geometricError 0, and the anchor of a cell appears exactly once — on
 * the cell root's inline description, never on its external-ref view (double
 * application would displace the whole cell).
 * <p>
 * How a description is written in a given 3D Tiles version is pinned by the
 * test of the respective emitter.
 */
class TilesetSerializerTest {
    private static final double GE_RATIO = 0.5;
    private static final Path OUTPUT_DIR = Path.of("out");
    private static final Path SUBTREES_DIR = OUTPUT_DIR.resolve("subtrees");

    // Scene tree under test (indices in parens, tile paths in brackets):
    //   globalRoot(0)
    //     aggRoot(1) [0]
    //       leafCell(2) [0,0]      — childless mesh node, cell root
    //       splitCell(3) [0,1]     — cell root with mixed-split children
    //         texChild(4) [0,1,0]  — mesh leaf
    //         untexChild(5) [0,1,1] — mesh leaf
    private SceneNode globalRoot;
    private SceneNode aggRoot;
    private SceneNode leafCell;
    private SceneNode splitCell;
    private Map<Integer, int[]> tilePaths;
    private final double[] leafCellAnchor = {8.25, 48.25, 25.0};
    private final double[] splitCellAnchor = {8.75, 48.75, 25.0};
    private final RecordingEmitter emitter = new RecordingEmitter();

    @Test
    void rootTilesetReferencesAggregationSubtree() throws IOException {
        buildTree();
        List<AttrField> attrFields = List.of(new AttrField("NAME", AttrType.STRING));
        new TilesetSerializer(emitter).writeRootTileset(OUTPUT_DIR, globalRoot, aggRoot,
                new double[]{8.0, 48.0, 0.0, 9.0, 49.0, 100.0}, attrFields, tilePaths, GE_RATIO);

        assertEquals(OUTPUT_DIR, emitter.entryDir);
        assertSame(attrFields, emitter.entryAttrFields);

        // Root geometricError = globalRoot radius × ratio, > 0 so Cesium
        // refines into the subtree child instead of rendering null content.
        TileSpec root = emitter.entryRoot;
        assertEquals(globalRoot.getBoundingVolume().getRadius() * GE_RATIO,
                root.geometricError(), 1e-9);
        assertTrue(root.geometricError() > 0);

        // The root covers the dataset extent, has no content of its own and
        // no anchor: placement happens per cell.
        assertEquals(8.0, root.bounds().getMinX());
        assertEquals(48.0, root.bounds().getMinY());
        assertEquals(0.0, root.bounds().getMinZ());
        assertEquals(9.0, root.bounds().getMaxX());
        assertEquals(49.0, root.bounds().getMaxY());
        assertEquals(100.0, root.bounds().getMaxZ());
        assertNull(root.content());
        assertNull(root.anchor());

        assertEquals(1, root.children().size());
        TileSpec aggRef = root.children().get(0);
        assertTrue(aggRef.isSubTilesetRef());
        assertArrayEquals(new int[]{0}, aggRef.content().path());
        assertSame(aggRoot.getBoundingVolume(), aggRef.bounds());
        assertEquals(aggRoot.getBoundingVolume().getRadius() * GE_RATIO,
                aggRef.geometricError(), 1e-9);
    }

    @Test
    void everyIntermediateNodeGetsItsOwnSubtreeFile() throws IOException {
        buildTree();
        AtomicInteger count = new AtomicInteger();

        new TilesetSerializer(emitter).writeSubTileset(SUBTREES_DIR, aggRoot,
                Set.of(2, 4, 5), tilePaths, cellAnchors(), count, GE_RATIO);

        // aggRoot [0] and splitCell [0,1] have children → two subtree files;
        // mesh leaves stay inline.
        assertEquals(2, count.get());
        assertEquals(Set.of("[0]", "[0, 1]"), emitter.subtrees.keySet());
        assertFalse(emitter.subtrees.containsKey("[0, 0]"),
                "childless mesh leaf must stay inline, not become a subtree file");
        assertEquals(List.of(SUBTREES_DIR, SUBTREES_DIR), emitter.subtreeDirs);
    }

    @Test
    void meshLeavesAreInlinedAndIntermediatesAreExternalRefs() throws IOException {
        buildTree();
        new TilesetSerializer(emitter).writeSubTileset(SUBTREES_DIR, aggRoot,
                Set.of(2, 4, 5), tilePaths, cellAnchors(), new AtomicInteger(), GE_RATIO);

        // Subtree [0]: aggRoot inline without content, leafCell inline with
        // its GLB, splitCell as external ref.
        TileSpec aggTile = emitter.subtrees.get("[0]");
        assertNull(aggTile.content());
        assertEquals(2, aggTile.children().size());

        TileSpec leafTile = aggTile.children().get(0);
        assertEquals(TileContentRef.Kind.GLB, leafTile.content().kind());
        assertArrayEquals(new int[]{0, 0}, leafTile.content().path());
        assertEquals(0.0, leafTile.geometricError(),
                "mesh leaves must carry geometricError 0");
        assertTrue(leafTile.children().isEmpty());

        TileSpec splitRef = aggTile.children().get(1);
        assertTrue(splitRef.isSubTilesetRef());
        assertArrayEquals(new int[]{0, 1}, splitRef.content().path());
        assertTrue(splitRef.children().isEmpty(),
                "external refs must not inline the subtree's children");

        // Subtree [0,1]: splitCell inline with its two mesh leaves.
        TileSpec splitTile = emitter.subtrees.get("[0, 1]");
        assertEquals(2, splitTile.children().size());
        assertEquals(TileContentRef.Kind.GLB, splitTile.children().get(0).content().kind());
        assertArrayEquals(new int[]{0, 1, 0}, splitTile.children().get(0).content().path());
        assertArrayEquals(new int[]{0, 1, 1}, splitTile.children().get(1).content().path());

        // Intermediate geometricError = R × ratio; propagated identically to
        // the external-ref view and the inline root of the subtree file.
        double expected = splitCell.getBoundingVolume().getRadius() * GE_RATIO;
        assertEquals(expected, splitRef.geometricError(), 1e-9);
        assertEquals(expected, splitTile.geometricError(), 1e-9);
        assertSame(splitCell.getBoundingVolume(), splitRef.bounds());
        assertSame(splitCell.getBoundingVolume(), splitTile.bounds());
    }

    @Test
    void meshNodeWithChildrenKeepsItsContentOnTheInlineRoot() throws IOException {
        buildTree();
        // splitCell(3) as a mesh node with children: an LOD-preview cell root.
        new TilesetSerializer(emitter).writeSubTileset(SUBTREES_DIR, aggRoot,
                Set.of(2, 3, 4, 5), tilePaths, cellAnchors(), new AtomicInteger(), GE_RATIO);

        // The external-ref view references the subtree file, never the GLB;
        // the GLB is the content of the inline root of that file.
        assertTrue(emitter.subtrees.get("[0]").children().get(1).isSubTilesetRef());
        TileSpec splitTile = emitter.subtrees.get("[0, 1]");
        assertEquals(TileContentRef.Kind.GLB, splitTile.content().kind());
        assertArrayEquals(new int[]{0, 1}, splitTile.content().path());
    }

    @Test
    void cellAnchorAppearsOnlyOnTheInlineDescription() throws IOException {
        buildTree();
        new TilesetSerializer(emitter).writeSubTileset(SUBTREES_DIR, aggRoot,
                Set.of(2, 4, 5), tilePaths, cellAnchors(), new AtomicInteger(), GE_RATIO);

        TileSpec aggTile = emitter.subtrees.get("[0]");
        assertNull(aggTile.anchor(), "aggregation nodes are not anchored");

        // Inline leaf cell carries its anchor.
        assertSame(leafCellAnchor, aggTile.children().get(0).anchor());

        // External-ref view of the split cell must not carry the anchor: it
        // is applied inside the referenced subtree file instead.
        assertNull(aggTile.children().get(1).anchor(),
                "an anchor on the external ref would be applied twice");
        TileSpec splitTile = emitter.subtrees.get("[0, 1]");
        assertSame(splitCellAnchor, splitTile.anchor());

        // Descendants of a cell root inherit its placement.
        assertNull(splitTile.children().get(0).anchor());
        assertNull(splitTile.children().get(1).anchor());
    }

    @Test
    void alwaysRefineRatioYieldsFiniteGeometricError() {
        buildTree();
        double geometricError = TilesetSerializer.computeGeometricError(
                aggRoot, Double.POSITIVE_INFINITY);
        assertEquals(1.0e10, geometricError, "Infinity is not valid JSON");
        assertEquals(0.0, TilesetSerializer.computeGeometricError(
                leafCell, Double.POSITIVE_INFINITY), "leaves stay at 0");
    }

    // ---- fixture -----------------------------------------------------------

    private void buildTree() {
        globalRoot = new SceneNode(0, 0);
        aggRoot = new SceneNode(1, 0);
        leafCell = new SceneNode(2, 1);
        splitCell = new SceneNode(3, 1);
        SceneNode texChild = new SceneNode(4, 2);
        SceneNode untexChild = new SceneNode(5, 2);

        BoundingVolume cellBox = BoundingVolume.ofBoundingBox(8.0, 48.0, 0.0, 8.5, 48.5, 50.0);
        BoundingVolume otherBox = BoundingVolume.ofBoundingBox(8.5, 48.5, 0.0, 9.0, 49.0, 50.0);
        leafCell.setBoundingVolume(cellBox);
        splitCell.setBoundingVolume(otherBox);
        texChild.setBoundingVolume(otherBox);
        untexChild.setBoundingVolume(otherBox);

        splitCell.addChild(texChild);
        splitCell.addChild(untexChild);
        aggRoot.addChild(leafCell);
        aggRoot.addChild(splitCell);
        aggRoot.updateBoundingVolume();
        globalRoot.addChild(aggRoot);
        globalRoot.updateBoundingVolume();

        tilePaths = TilePaths.buildPathIndex(aggRoot);
    }

    private Map<Integer, double[]> cellAnchors() {
        return Map.of(2, leafCellAnchor, 3, splitCellAnchor);
    }

    /** Records the descriptions instead of writing files. */
    private static class RecordingEmitter implements TilesetEmitter {
        private Path entryDir;
        private TileSpec entryRoot;
        private List<AttrField> entryAttrFields;
        // Keyed by the printed tile path of the subtree root.
        private final Map<String, TileSpec> subtrees = new LinkedHashMap<>();
        private final List<Path> subtreeDirs = new ArrayList<>();

        @Override
        public String entryFileName() {
            return "entry";
        }

        @Override
        public void writeEntryTileset(Path outputDir, TileSpec root, List<AttrField> attrFields) {
            entryDir = outputDir;
            entryRoot = root;
            entryAttrFields = attrFields;
        }

        @Override
        public void writeSubTileset(Path subtreesDir, int[] rootPath, TileSpec root) {
            subtrees.put(Arrays.toString(rootPath), root);
            subtreeDirs.add(subtreesDir);
        }
    }
}
