/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.encoder.tiles3d;

import org.citydb.vis.model.AttrField;
import org.citydb.vis.model.tiles3d.TileContentRef;
import org.citydb.vis.model.tiles3d.TileSpec;
import org.citydb.vis.scene.BoundingVolume;
import org.citydb.vis.scene.SceneNode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Splits the scene tree into multi-level 3D Tiles tileset files and hands
 * each file to a {@link TilesetEmitter} as a version-neutral
 * {@link TileSpec} description. This class decides what goes into which
 * file; how a file looks in a given 3D Tiles version is up to the emitter.
 * <p>
 * Structural per-level split: every scene node that has children is
 * externalized as its own subtree file; only childless leaves (cell
 * mesh nodes / mixed-split textured+untextured pair) stay inline with
 * their GLB content on the parent. Each resulting file therefore has a
 * uniform shape — a single aggregation root plus its direct children,
 * which are either external subtree references or inline mesh leaves.
 * Split subtree files live at a path derived from the scene node's
 * position in the aggregation tree, mirroring the {@code tiles/} layout.
 */
public class TilesetSerializer {
    private static final double ALWAYS_REFINE_GE = 1.0e10;

    /**
     * Traversal-invariant state threaded through the recursive subtree
     * writers. A single {@code Ctx} is reused across every subtree file
     * produced from one aggregation root.
     */
    private record Ctx(Set<Integer> meshNodeIndices,
                       Map<Integer, int[]> tilePaths,
                       Map<Integer, double[]> cellAnchors,
                       Path subtreesDir,
                       AtomicInteger subtreeFileCount,
                       double geRatio) {
    }

    private final TilesetEmitter emitter;

    public TilesetSerializer(TilesetEmitter emitter) {
        this.emitter = emitter;
    }

    /**
     * Compute geometric error for a node: {@code R × geRatio} for
     * intermediate nodes, {@code 0} for leaf nodes.
     * <p>
     * {@code geRatio} ties the geometric error to the unified
     * {@code --screen-pixel-threshold} target via
     * {@code geRatio = 16 / screenPixelThreshold}. At Cesium's default runtime
     * {@code maximumScreenSpaceError = 16}, this makes a tile refine when
     * its projected MBS radius exceeds {@code screenPixelThreshold} pixels —
     * identical to the I3S refine point at the same parameter.
     * <p>
     * When {@code screenPixelThreshold == 0} the caller passes
     * {@code POSITIVE_INFINITY} as {@code geRatio}; we collapse that to
     * {@link #ALWAYS_REFINE_GE} (a finite, JSON-safe huge value) so Cesium
     * always sees SSE above its threshold and refines into the leaves.
     */
    public static double computeGeometricError(SceneNode node, double geRatio) {
        if (node.getChildren().isEmpty()) return 0;
        BoundingVolume bv = node.getBoundingVolume();
        if (bv == null) return 0;
        if (Double.isInfinite(geRatio)) return ALWAYS_REFINE_GE;
        return bv.getRadius() * geRatio;
    }

    // ---- Entry tileset --------------------------------------------------

    /**
     * Write the entry tileset. It carries the per-feature attribute columns
     * and contains a single external ref to the aggregation root's subtree
     * file — regardless of cell count, so the entry file stays small for
     * city-scale datasets. The root tile has no anchor: placement into
     * global ECEF happens per cell via the anchor each cell root carries,
     * which keeps cells tangent to the ellipsoid at their own centers
     * instead of on a single dataset-wide tangent plane.
     * <p>
     * {@code extent} is the dataset extent as
     * {@code [minX, minY, minZ, maxX, maxY, maxZ]} (degrees for X/Y, meters
     * for Z).
     */
    public void writeRootTileset(Path outputDir, SceneNode globalRoot,
                                 SceneNode aggRoot,
                                 double[] extent, List<AttrField> attrFields,
                                 Map<Integer, int[]> tilePaths,
                                 double geRatio) throws IOException {
        // Root's geometricError must be > 0 so Cesium's SSE check triggers
        // refinement into the subtree child. Using globalRoot's R × geRatio
        // covers the full dataset and stays > 0 as long as any geometry
        // exists, which also works for small/shallow datasets where
        // leaf-derived errors would be 0 (Cesium would then render the
        // root's null content instead of loading children).
        double rootGeo = computeGeometricError(globalRoot, geRatio);
        double aggGeo = computeGeometricError(aggRoot, geRatio);

        TileSpec aggRef = new TileSpec(aggRoot.getBoundingVolume(), aggGeo,
                TileContentRef.subTileset(tilePaths.get(aggRoot.getIndex())), null, List.of());
        TileSpec root = new TileSpec(
                BoundingVolume.ofBoundingBox(extent[0], extent[1], extent[2],
                        extent[3], extent[4], extent[5]),
                rootGeo, null, null, List.of(aggRef));

        emitter.writeEntryTileset(outputDir, root, attrFields);
    }

    // ---- Per-level sub-tilesets -----------------------------------------

    /**
     * Write the subtree file of {@code subtreeRoot} and, recursively, of
     * every descendant that has children. {@code cellAnchors} maps the node
     * index of each cell root to the geodetic position
     * {@code [longitude°, latitude°, height m]} its content is encoded
     * relative to.
     */
    public void writeSubTileset(Path subtreesDir, SceneNode subtreeRoot,
                                Set<Integer> meshNodeIndices,
                                Map<Integer, int[]> tilePaths,
                                Map<Integer, double[]> cellAnchors,
                                AtomicInteger subtreeFileCount,
                                double geRatio) throws IOException {
        Ctx ctx = new Ctx(meshNodeIndices, tilePaths, cellAnchors,
                subtreesDir, subtreeFileCount, geRatio);
        writeSubtreeFile(ctx, subtreeRoot);
    }

    /**
     * Describe and write a single subtree file: {@code root} becomes the
     * inline root, its children become either external refs (if they have
     * children of their own — always the case for aggregation nodes and
     * mixed cell roots) or inline mesh leaves pointing at their GLB. The
     * depth of any one file is therefore exactly two: root + direct children.
     */
    private void writeSubtreeFile(Ctx ctx, SceneNode root) throws IOException {
        List<TileSpec> children = new ArrayList<>(root.getChildren().size());
        for (SceneNode child : root.getChildren()) {
            double childGeo = computeGeometricError(child, ctx.geRatio());

            if (child.getChildren().isEmpty()) {
                // Leaf: inline with its GLB content (or none if not a mesh node).
                children.add(inlineTile(ctx, child, childGeo, List.of()));
            } else {
                // Aggregation / intermediate: externalize to its own subtree
                // file. The reference carries no anchor even if the child is
                // a cell root — the anchor goes on the inline root of the
                // child's own file, so the placement is applied exactly once
                // across the external-tileset boundary.
                children.add(new TileSpec(child.getBoundingVolume(), childGeo,
                        TileContentRef.subTileset(ctx.tilePaths().get(child.getIndex())),
                        null, List.of()));
                writeSubtreeFile(ctx, child);
            }
        }

        double rootGeo = computeGeometricError(root, ctx.geRatio());
        emitter.writeSubTileset(ctx.subtreesDir(), ctx.tilePaths().get(root.getIndex()),
                inlineTile(ctx, root, rootGeo, children));
        ctx.subtreeFileCount().incrementAndGet();
    }

    /**
     * Describe a node that is part of the file being written. Cell roots
     * carry the anchor of their cell; all cell content (the node plus every
     * descendant) is encoded relative to that anchor and inherits its
     * placement.
     */
    private static TileSpec inlineTile(Ctx ctx, SceneNode node, double geometricError,
                                       List<TileSpec> children) {
        TileContentRef content = ctx.meshNodeIndices().contains(node.getIndex())
                ? TileContentRef.glb(ctx.tilePaths().get(node.getIndex()))
                : null;
        return new TileSpec(node.getBoundingVolume(), geometricError, content,
                ctx.cellAnchors().get(node.getIndex()), children);
    }
}
