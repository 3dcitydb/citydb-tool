/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.writer.i3s;

import org.citydb.vis.writer.VisWriter;

import org.citydb.core.file.OutputFile;
import org.citydb.io.writer.WriteException;
import org.citydb.io.writer.WriteOptions;
import org.citydb.vis.options.I3SFormatOptions;
import org.citydb.vis.pipeline.PipelineContext;
import org.citydb.vis.VisExportException;
import org.citydb.vis.appearance.AtlasMode;
import org.citydb.vis.appearance.TextureAtlas;
import org.citydb.vis.encoder.i3s.I3SAttributeEncoder;
import org.citydb.vis.encoder.i3s.I3SGeometryEncoder;
import org.citydb.vis.encoder.i3s.I3SJsonSerializer;
import org.citydb.vis.model.AttrField;
import org.citydb.vis.model.FeatureData;
import org.citydb.vis.model.i3s.SceneLayer;
import org.citydb.vis.scene.SceneNode;
import org.citydb.vis.styling.ObjectStyleRegistry;
import org.citydb.vis.util.FileHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Writes city model features to the OGC I3S (Indexed 3D Scene Layer) format.
 * <p>
 * Extends the format-agnostic {@link VisWriter} pipeline with I3S-specific
 * output: the uncompressed legacy I3S 1.9 binary geometry buffer, I3S JSON
 * metadata (scene layer descriptor, node pages, per-node features), binary
 * attribute buffers, and texture files.
 * <p>
 * <b>Coordinate system:</b> the current implementation hard-codes the output
 * CRS to EPSG:4326 (WGS 84, lon/lat/ellipsoid-height). This is a simplification
 * of the writer, not a limitation of the I3S specification — I3S allows any
 * valid {@code spatialReference} (geographic or projected). The choice is
 * driven by two practical constraints:
 * <ul>
 *   <li>CesiumJS's I3S loader is most mature on the global / geographic path
 *       (ENU-to-ECEF at each node center); projected CRS support is less
 *       well-trodden.</li>
 *   <li>All internal math in this module — ENU-to-ECEF normal rotation in
 *       {@link I3SGeometryEncoder}, the {@code 111320·cos(lat)} degree-to-meter
 *       conversions in {@link org.citydb.vis.geometry.PolygonTriangulator} and
 *       {@link org.citydb.vis.scene.BoundingVolume}, and the legacy buffer's
 *       {@code Float32×3} positions (X/Y in degree-offsets from MBS center,
 *       Z in meters) — assumes {@code X=longitude°, Y=latitude°, Z=meters}.</li>
 * </ul>
 * Supporting other CRS would require revisiting every site above, not just
 * changing the declared {@code wkid}.
 */
public class I3SWriter extends VisWriter {
    private static final int EPSG_4326 = 4326;

    private static final Logger logger = LoggerFactory.getLogger(I3SWriter.class);
    private final I3SAttributeEncoder i3sAttributeEncoder;
    private final I3SGeometryEncoder geometryEncoder;
    private final I3SJsonSerializer jsonSerializer;

    public I3SWriter(OutputFile outputFile, WriteOptions options) throws WriteException {
        this(validateOutputFile(outputFile, "I3S"),
                loadFormatOptions(options, I3SFormatOptions.class, I3SFormatOptions::new, "I3S"),
                new I3SAttributeEncoder(),
                options);
    }

    private I3SWriter(OutputFile outputFile,
                      I3SFormatOptions formatOptions,
                      I3SAttributeEncoder attributeEncoder,
                      WriteOptions writeOptions) throws WriteException {
        super(validateSlpkTarget(outputFile, formatOptions), formatOptions, attributeEncoder, writeOptions);
        this.i3sAttributeEncoder = attributeEncoder;
        this.geometryEncoder = new I3SGeometryEncoder();
        this.jsonSerializer = new I3SJsonSerializer();
    }

    /**
     * Check the target of an SLPK export before any work is done: the archive
     * is only written at the very end, after the whole scene has been
     * exported, so a target that cannot work would otherwise cost a complete
     * run. Runs ahead of the superclass constructor, which already allocates
     * the temporary stores.
     */
    private static OutputFile validateSlpkTarget(OutputFile outputFile, I3SFormatOptions formatOptions)
            throws WriteException {
        if (!formatOptions.isSlpk()) {
            return outputFile;
        }

        Path slpkFile = slpkTarget(outputFile);
        if (Files.isDirectory(slpkFile)) {
            throw new WriteException("The SLPK output path " + slpkFile.toAbsolutePath() +
                    " is a directory. Specify a file path.");
        }

        // An explicitly given extension is kept as is; only point out that
        // the archive will not be recognized as a scene layer package.
        if (!slpkFile.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".slpk")) {
            logger.warn("The SLPK output file {} does not have the extension .slpk. " +
                    "ArcGIS only recognizes scene layer packages by that extension.", slpkFile);
        }

        return outputFile;
    }

    /**
     * The file an SLPK export writes its archive to: the output file, with
     * {@code .slpk} appended if it was given without an extension
     * ({@code -o data}), so the archive is recognizable as a scene layer
     * package.
     */
    private static Path slpkTarget(OutputFile outputFile) {
        Path slpkFile = outputFile.getFile();
        if (slpkFile.equals(FileHelper.stripExtension(slpkFile))) {
            slpkFile = slpkFile.resolveSibling(slpkFile.getFileName() + ".slpk");
        }
        return slpkFile;
    }

    // ---- Format-specific output ---------------------------------------------

    @Override
    protected void writeOutput(PipelineContext ctx) throws VisExportException {
        List<SceneNode> allNodes = ctx.allNodes();
        Set<Integer> meshNodeIndices = ctx.meshNodeIndices();
        double[] extent = ctx.extent();
        List<AttrField> attrFields = ctx.attrFields();
        boolean hasTextures = ctx.hasTextures();
        I3SFormatOptions options = (I3SFormatOptions) getFormatOptions();
        ObjectStyleRegistry styleRegistry = options.getStyleRegistry();
        // "Layer bakes per-vertex colour" widens the X3DMaterial signal so
        // that intra-feature-mixed textured nodes can also carry COLOR_0:
        // their white-pixel-UV triangles bake --default-color / per-type
        // styles into COLOR_0 (texture sample is white, so white × COLOR_0
        // = COLOR_0). Without this widening, the textured slot stays at
        // GeometryDefinition.textured() with no color in the legacy buffer
        // schema, and Cesium ignores any per-vertex colour we encode.
        boolean hasColors = ctx.hasColors()
                || styleRegistry.defaultStyle().hasNonDefaultColor()
                || styleRegistry.hasOverrides();
        // Set I3S LOD thresholds on the tree
        int lodThreshold = lodThresholdFor(getFormatOptions().getScreenPixelThreshold());
        setLodThresholds(allNodes, lodThreshold);

        boolean slpk = options.isSlpk();
        boolean enableShading = options.isEnableShading();
        // Force NORMAL into the legacy buffer when packaging an SLPK:
        // ArcGIS Pro / Online refuse to load a scene layer whose legacy
        // geometry buffer omits NORMAL (mis-parses the per-vertex stream
        // and surfaces a red error indicator). SLPK is overwhelmingly an
        // ArcGIS-targeted format, so silently flipping the switch saves
        // the user a hard-to-diagnose failure mode. Log so the change is
        // visible if anyone wonders why their unlit-mode SLPK still
        // carries shading.
        if (slpk && !enableShading) {
            logger.info("--slpk implies --enable-shading: ArcGIS Pro / Online " +
                    "require NORMAL in the legacy geometry buffer. Forcing " +
                    "shading on for this export.");
            enableShading = true;
        }
        SceneLayer sceneLayer = buildSceneLayer(extent);
        if (!slpk) {
            // Loose-folder export: the scene layer lives in the folder named
            // after the output file (data.i3s -> data/).
            writeI3SFolder(FileHelper.stripExtension(getOutputFile().getFile()), sceneLayer, allNodes,
                    attrFields, meshNodeIndices, hasTextures, hasColors, enableShading, styleRegistry);
            return;
        }

        // SLPK export: the folder structure is only an intermediate product
        // that is deleted again after packaging. It therefore goes into a
        // freshly created, uniquely named staging folder next to the SLPK —
        // never into the folder named after the output file (city.slpk ->
        // city/), which may already exist and hold unrelated user data that
        // the cleanup below would delete along with the intermediate files.
        Path stagingDir = createSlpkStagingDir();
        try {
            writeI3SFolder(stagingDir, sceneLayer, allNodes, attrFields, meshNodeIndices,
                    hasTextures, hasColors, enableShading, styleRegistry);
            packageAsSlpk(stagingDir);
        } catch (IOException e) {
            throw new VisExportException("Failed to package I3S output as SLPK.", e);
        } finally {
            // Also runs when writing or packaging failed: the staging folder
            // is useless without the archive.
            logger.info("Removing intermediate folder: {}", stagingDir);
            FileHelper.deleteDirectoryTree(stagingDir, numberOfThreads());
            // The deletion is best effort and reports nothing itself.
            if (Files.exists(stagingDir)) {
                logger.warn("Failed to remove the intermediate folder {}. It can be deleted manually.",
                        stagingDir);
            }
        }
    }

    /**
     * Create the staging folder for the intermediate I3S folder structure of
     * an SLPK export. It is placed in the SLPK's own directory, so the
     * intermediate files need the same volume and free space as before, and
     * {@link Files#createTempDirectory} guarantees a name that did not exist.
     */
    private Path createSlpkStagingDir() throws VisExportException {
        Path outputParent = getOutputFile().getFile().toAbsolutePath().normalize().getParent();
        try {
            Files.createDirectories(outputParent);
            return Files.createTempDirectory(outputParent, ".citydb-vis-slpk-");
        } catch (IOException e) {
            throw new VisExportException("Failed to create the intermediate folder for the SLPK export in "
                    + outputParent + ".", e);
        }
    }

    /**
     * Package the I3S folder structure in {@code stagingDir} as an SLPK file
     * at the output path. The caller removes the staging folder.
     */
    private void packageAsSlpk(Path stagingDir) throws IOException {
        Path slpkFile = slpkTarget(getOutputFile());
        logger.info("Packaging I3S output as SLPK: {}", slpkFile);
        SlpkPackager.pack(stagingDir, slpkFile);
    }

    private static void setLodThresholds(List<SceneNode> nodes, int lodThreshold) {
        for (SceneNode node : nodes) {
            node.setLodThreshold(lodThreshold);
        }
    }

    /**
     * Derive the I3S {@code lodThreshold} (pixels²) from the unified
     * {@code screenPixelThreshold} parameter so I3S refines at the same
     * projected MBS radius as 3D Tiles.
     * <p>
     * Both formats refine when the projected MBS radius exceeds
     * {@code screenPixelThreshold} pixels. The projected disk's area is
     * {@code π × r²}, which is what I3S compares against. The result must
     * be an integer — ArcGIS rejects float values in node pages.
     */
    private static int lodThresholdFor(double pixelThreshold) {
        return (int) Math.round(Math.PI * pixelThreshold * pixelThreshold);
    }

    private static SceneLayer buildSceneLayer(double[] extent) {
        SceneLayer layer = new SceneLayer();
        layer.setName("3DCityDB I3S Export");
        layer.setDescription("Exported from 3DCityDB using citydb-tool");
        layer.setExtent(extent);
        layer.setWkid(EPSG_4326);
        return layer;
    }

    /**
     * Write I3S folder structure below {@code outputDir} with fully parallel
     * node processing.
     */
    private void writeI3SFolder(Path outputDir, SceneLayer sceneLayer, List<SceneNode> allNodes,
                                List<AttrField> attrFields,
                                Set<Integer> meshNodeIndices,
                                boolean hasTextures,
                                boolean hasColors,
                                boolean enableShading,
                                ObjectStyleRegistry styleRegistry) throws VisExportException {
        Path layerDir = outputDir.resolve("layers").resolve("0");

        boolean hasStyleOverrides = styleRegistry.hasOverrides();

        try {
            Files.createDirectories(layerDir);
            jsonSerializer.writeSceneLayerJson(layerDir, sceneLayer, attrFields,
                    hasTextures, hasColors, hasStyleOverrides, enableShading,
                    styleRegistry.defaultStyle());
        } catch (IOException e) {
            throw new VisExportException("Failed to write I3S scene layer JSON.", e);
        }

        // Parallel: encode geometry + write features/attributes per node.
        Set<Integer> effectiveMeshIndices = nodeAssembler().processNodesParallel(allNodes, meshNodeIndices,
                node -> writeNodeOutput(node, layerDir, attrFields, hasColors, enableShading,
                        styleRegistry));

        if (hasStyleOverrides && logger.isDebugEnabled()) {
            int textured = geometryEncoder.getTexturedNodesWithStyleConfig();
            int x3d = geometryEncoder.getX3DNodesWithStyleOverride();
            if (textured > 0) {
                logger.debug("--feature-type-style: {} textured node(s) cannot fully apply " +
                        "overrides (I3S is one-material-per-node; styling only bakes onto " +
                        "untextured / white-pixel triangles).", textured);
            }
            if (x3d > 0) {
                String shading = enableShading ? "PBR-shaded" : "unlit";
                logger.debug("--feature-type-style: {} X3DMaterial node(s) bake overrides into " +
                        "COLOR_0 and render {}.", x3d, shading);
            }
        }

        logger.info("Writing I3S node pages for {} node(s)...", allNodes.size());
        try {
            // Node pages AFTER geometry so vertex counts are accurate
            jsonSerializer.writeNodePages(layerDir, allNodes, effectiveMeshIndices,
                    hasTextures);
        } catch (IOException e) {
            throw new VisExportException("Failed to write I3S node pages.", e);
        }

        try {
            // Per-attribute statistics resources — populated incrementally
            // during the parallel attribute write above (see
            // I3SAttributeEncoder.writeNodeAttributes), now snapshotted
            // and emitted as JSON files referenced from the layer's
            // statisticsInfo[] array.
            jsonSerializer.writeStatistics(layerDir, attrFields,
                    i3sAttributeEncoder.snapshotStats());
        } catch (IOException e) {
            throw new VisExportException("Failed to write I3S statistics.", e);
        }
    }

    /**
     * Process a single mesh node end-to-end: merge meshes from the sharded
     * store, build the texture atlas (if any), encode the legacy geometry
     * buffer, and write per-node feature/attribute JSON files.
     */
    private boolean writeNodeOutput(SceneNode node, Path layerDir,
                                    List<AttrField> attrFields,
                                    boolean layerHasColors,
                                    boolean enableShading,
                                    ObjectStyleRegistry styleRegistry) throws VisExportException {
        return nodeAssembler().writeNode(node, AtlasMode.SINGLE_ATLAS, "I3S", (prepared, features) -> {
            node.setMesh(prepared.mesh());
            I3SGeometryEncoder.NodeGeometryResult geomResult =
                    geometryEncoder.writeNodeGeometry(layerDir, node, layerHasColors,
                            enableShading, styleRegistry);
            if (geomResult == null) {
                return false;
            }
            List<Long> validFeatureIds = geomResult.rangeFeatureIds();
            List<double[]> featureAabbs = geomResult.featureAabbs();

            // Geometry confirmed — now safe to materialize the atlas file.
            // I3S is guaranteed single-page (prepareNodeMesh called with
            // AtlasMode.SINGLE_ATLAS), so atlases.get(0) is the only page.
            if (!prepared.atlases().isEmpty()) {
                TextureAtlas atlas = prepared.atlases().get(0);
                Path textureDir = layerDir.resolve("nodes")
                        .resolve(String.valueOf(node.getIndex())).resolve("textures");
                Files.createDirectories(textureDir);
                atlas.write(textureDir.resolve("0"));
                // Record the texel count (width × height) so the node page can
                // emit texelCountHint, which ArcGIS Pro requires for rendering.
                node.setTexelCountHint(atlas.getWidth() * atlas.getHeight());
            }

            // Align features with valid face ranges — degenerate filtering may
            // have removed all triangles for some features, causing fewer face
            // ranges than input features. Feature/attribute output must match
            // the legacy buffer's per-feature featureId/faceRange order.
            List<FeatureData> featureDataList = features;
            if (validFeatureIds.size() < featureDataList.size()) {
                featureDataList = FeatureData.reorderByIds(featureDataList, validFeatureIds);
                node.setFeatureCount(featureDataList.size());
            }

            jsonSerializer.writeNodeFeatures(layerDir, node, featureDataList, featureAabbs);
            jsonSerializer.writeNodeSharedResource(layerDir, node);
            i3sAttributeEncoder.writeNodeAttributes(layerDir, node, attrFields,
                    featureDataList);
            return true;
        });
    }

}
