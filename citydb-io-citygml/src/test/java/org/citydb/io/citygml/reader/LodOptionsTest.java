/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader;

import org.citydb.core.file.input.RegularInputFile;
import org.citydb.core.json.JsonMapping;
import org.citydb.io.IOAdapter;
import org.citydb.io.citygml.CityGMLAdapter;
import org.citydb.io.citygml.CityJSONAdapter;
import org.citydb.io.citygml.reader.options.*;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadOptions;
import org.citydb.model.appearance.X3DMaterial;
import org.citydb.model.feature.Feature;
import org.citydb.model.geometry.Geometry;
import org.citydb.model.geometry.SurfaceCollection;
import org.citydb.model.property.FeatureProperty;
import org.citydb.model.property.GeometryProperty;
import org.citydb.model.property.ImplicitGeometryProperty;
import org.citydb.model.walker.ModelWalker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class LodOptionsTest {
    private static final String CITYGML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <core:CityModel xmlns:core="http://www.opengis.net/citygml/2.0"
                            xmlns:bldg="http://www.opengis.net/citygml/building/2.0"
                            xmlns:gml="http://www.opengis.net/gml">
              <core:cityObjectMember>
                <bldg:Building gml:id="A">
                  <bldg:lod1MultiSurface>%1$s</bldg:lod1MultiSurface>
                  <bldg:lod2MultiSurface>%1$s</bldg:lod2MultiSurface>
                  <bldg:boundedBy>
                    <bldg:WallSurface gml:id="W">
                      <bldg:lod2MultiSurface>%1$s</bldg:lod2MultiSurface>
                      <bldg:lod3MultiSurface>%1$s</bldg:lod3MultiSurface>
                    </bldg:WallSurface>
                  </bldg:boundedBy>
                  <bldg:boundedBy>
                    <bldg:RoofSurface gml:id="R">
                      <bldg:lod3MultiSurface>%1$s</bldg:lod3MultiSurface>
                    </bldg:RoofSurface>
                  </bldg:boundedBy>
                  <bldg:consistsOfBuildingPart>
                    <bldg:BuildingPart gml:id="P">
                      <bldg:boundedBy>
                        <bldg:WallSurface gml:id="X">
                          <bldg:lod2MultiSurface>%1$s</bldg:lod2MultiSurface>
                        </bldg:WallSurface>
                      </bldg:boundedBy>
                    </bldg:BuildingPart>
                  </bldg:consistsOfBuildingPart>
                  <bldg:consistsOfBuildingPart>
                    <bldg:BuildingPart gml:id="Q"/>
                  </bldg:consistsOfBuildingPart>
                </bldg:Building>
              </core:cityObjectMember>
              <core:cityObjectMember>
                <bldg:Building gml:id="B">
                  <bldg:lod1MultiSurface>%1$s</bldg:lod1MultiSurface>
                  <bldg:consistsOfBuildingPart>
                    <bldg:BuildingPart gml:id="C">
                      <bldg:lod1MultiSurface>%1$s</bldg:lod1MultiSurface>
                    </bldg:BuildingPart>
                  </bldg:consistsOfBuildingPart>
                </bldg:Building>
              </core:cityObjectMember>
            </core:CityModel>
            """.formatted("""
            <gml:MultiSurface srsDimension="3">
              <gml:surfaceMember>
                <gml:Polygon>
                  <gml:exterior>
                    <gml:LinearRing>
                      <gml:posList>0 0 0 1 0 0 1 1 0 0 1 0 0 0 0</gml:posList>
                    </gml:LinearRing>
                  </gml:exterior>
                </gml:Polygon>
              </gml:surfaceMember>
            </gml:MultiSurface>""");

    private static final String CITYJSON = """
            {
              "type": "CityJSON",
              "version": "2.0",
              "transform": {"scale": [1.0, 1.0, 1.0], "translate": [0.0, 0.0, 0.0]},
              "CityObjects": {
                "A": {
                  "type": "Building",
                  "children": ["P", "Q"],
                  "geometry": [
                    {"type": "Solid", "lod": "1", "boundaries": [[[[0, 1, 2, 3]]]]},
                    {"type": "MultiSurface", "lod": "2.2", "boundaries": [[[0, 1, 2, 3]]]}
                  ]
                },
                "P": {
                  "type": "BuildingPart",
                  "parents": ["A"],
                  "geometry": [
                    {"type": "Solid", "lod": "1", "boundaries": [[[[0, 1, 2, 3]]]]}
                  ]
                },
                "Q": {
                  "type": "BuildingPart",
                  "parents": ["A"]
                },
                "B": {
                  "type": "Building",
                  "geometry": [
                    {"type": "Solid", "lod": "1", "boundaries": [[[[0, 1, 2, 3]]]]}
                  ]
                }
              },
              "vertices": [[0, 0, 0], [1, 0, 0], [1, 1, 0], [0, 1, 0]]
            }
            """;

    @TempDir
    Path tempDir;

    @Test
    void cityGMLWithoutLodOptions() throws Exception {
        assertEquals(List.of(
                "Building A [1, 2] (BuildingPart P (WallSurface X [2]), BuildingPart Q, " +
                        "RoofSurface R [3], WallSurface W [2, 3])",
                "Building B [1] (BuildingPart C [1])"
        ), read(new CityGMLAdapter(), "test.gml", CITYGML, null));
    }

    @Test
    void cityGMLKeepLod() throws Exception {
        // R loses its only geometry and is removed. Q never had any geometry and is kept. P has no
        // geometry itself but is kept as structural ancestor of X. B loses all geometry and is removed.
        assertEquals(List.of(
                "Building A [2] (BuildingPart P (WallSurface X [2]), BuildingPart Q, WallSurface W [2])"
        ), read(new CityGMLAdapter(), "test.gml", CITYGML, new LodOptions().withLod(2)));
    }

    @Test
    void cityGMLKeepLodWithEmptyFeatures() throws Exception {
        // only geometry is removed
        assertEquals(List.of(
                "Building A [2] (BuildingPart P (WallSurface X [2]), BuildingPart Q, RoofSurface R, " +
                        "WallSurface W [2])",
                "Building B (BuildingPart C)"
        ), read(new CityGMLAdapter(), "test.gml", CITYGML, new LodOptions()
                .withLod(2)
                .setEmptyFeatures(EmptyFeatureMode.KEEP)));
    }

    @Test
    void cityGMLRemoveLod() throws Exception {
        // R loses its only geometry and is removed, Q never had any geometry and is kept
        assertEquals(List.of(
                "Building A [1, 2] (BuildingPart P (WallSurface X [2]), BuildingPart Q, WallSurface W [2])",
                "Building B [1] (BuildingPart C [1])"
        ), read(new CityGMLAdapter(), "test.gml", CITYGML, new LodOptions()
                .withLod(3)
                .setMode(LodMode.REMOVE)));
    }

    @Test
    void cityGMLMaximumLod() throws Exception {
        // the maximum LoD is determined per top-level feature: LoD 3 for A and LoD 1 for B. X loses its
        // only geometry and is removed together with its ancestor P, which has no other content.
        assertEquals(List.of(
                "Building A (BuildingPart Q, RoofSurface R [3], WallSurface W [3])",
                "Building B [1] (BuildingPart C [1])"
        ), read(new CityGMLAdapter(), "test.gml", CITYGML, new LodOptions().setMode(LodMode.MAXIMUM)));
    }

    @Test
    void terrainIntersectionCurveDoesNotDefineMinimumOrMaximumLod() throws Exception {
        LodOptions minimum = new LodOptions().setMode(LodMode.MINIMUM);
        LodOptions maximum = new LodOptions().setMode(LodMode.MAXIMUM);

        assertEquals(List.of("Building A [3]"), readTerrainIntersection(maximum, List.of(3), List.of(4)));
        assertEquals(List.of("Building A [2]"), readTerrainIntersection(maximum, List.of(2), List.of(3)));
        assertEquals(List.of("Building A [2]"), readTerrainIntersection(minimum, List.of(2), List.of(1)));
        assertEquals(List.of("Building A [4]"), readTerrainIntersection(maximum, List.of(3, 4), List.of(4)));
        assertEquals(List.of("Building A [4]"), readTerrainIntersection(maximum, List.of(), List.of(3, 4)));
        assertEquals(List.of("Building A [3]"), readTerrainIntersection(new LodOptions()
                .withLod(3)
                .setMode(LodMode.MAXIMUM), List.of(2), List.of(3)));
    }

    @Test
    void materialsOfRemovedSolidsAreRemoved() throws Exception {
        assertEquals(List.of("LOD1", "LOD2"), readMaterials(null));
        assertEquals(List.of("LOD1"), readMaterials(new LodOptions().withLod(1)));
        assertEquals(List.of("LOD2"), readMaterials(new LodOptions().withLod(2)));
    }

    @Test
    void cityGMLForIntegration() throws Exception {
        // like cityGMLKeepLod, but B is returned although it has no LoD 2 geometry left
        assertEquals(List.of(
                "Building A [2] (BuildingPart P (WallSurface X [2]), BuildingPart Q, WallSurface W [2])",
                "Building B"
        ), read(new CityGMLAdapter(), "test.gml", CITYGML, integrationOptions(2)));
    }

    @Test
    void cityJSONWithoutLodOptions() throws Exception {
        assertEquals(List.of(
                "Building A [1, 2] (BuildingPart P [1], BuildingPart Q)",
                "Building B [1]"
        ), read(new CityJSONAdapter(), "test.city.json", CITYJSON, null));
    }

    @Test
    void cityJSONKeepLod() throws Exception {
        // the sub-LoD 2.2 is selected by LoD 2. P loses its only geometry and is removed, Q never had
        // any geometry and is kept. B loses all geometry and is removed.
        assertEquals(List.of(
                "Building A [2] (BuildingPart Q)"
        ), read(new CityJSONAdapter(), "test.city.json", CITYJSON, new LodOptions().withLod(2)));
    }

    @Test
    void cityJSONForIntegration() throws Exception {
        assertEquals(List.of(
                "Building A [2] (BuildingPart Q)",
                "Building B"
        ), read(new CityJSONAdapter(), "test.city.json", CITYJSON, integrationOptions(2)));
    }

    @Test
    void cityJSONLodMapping() throws Exception {
        String content = """
                {
                  "type": "CityJSON",
                  "version": "2.0",
                  "transform": {"scale": [1.0, 1.0, 1.0], "translate": [0.0, 0.0, 0.0]},
                  "CityObjects": {
                    "A": {
                      "type": "Building",
                      "geometry": [
                        {"type": "Solid", "lod": "2.0", "boundaries": [[[[0, 1, 2, 3]]]]},
                        {"type": "MultiSurface", "lod": "2.1", "boundaries": [[[0, 1, 2, 3]], [[3, 2, 1, 0]]]},
                        {"type": "MultiSurface", "lod": "2.2", "boundaries": [[[0, 1, 2, 3]]]}
                      ]
                    }
                  },
                  "vertices": [[0, 0, 0], [1, 0, 0], [1, 1, 0], [0, 1, 0]]
                }
                """;

        // only one sub-LoD per integer LoD is imported
        assertEquals(List.of("MULTI_SURFACE (1)"), readGeometryTypes(content, null));
        assertEquals(List.of("SOLID"), readGeometryTypes(content, new LodMappingOptions()
                .setStrategy(LodMappingStrategy.MINIMUM)));
        assertEquals(List.of("MULTI_SURFACE (2)"), readGeometryTypes(content, new LodMappingOptions()
                .withMapping(2, "2.1")));

        // the strategy is used if the city object has no geometry in the mapped LoD
        assertEquals(List.of("SOLID"), readGeometryTypes(content, new LodMappingOptions()
                .withMapping(2, "2.3")
                .setStrategy(LodMappingStrategy.MINIMUM)));

        // invalid mappings are ignored
        assertEquals(List.of("MULTI_SURFACE (1)"), readGeometryTypes(content, new LodMappingOptions()
                .withMapping(2, "3.1")));
        assertEquals(List.of("MULTI_SURFACE (1)"), readGeometryTypes(content, new LodMappingOptions()
                .withMapping(2, "two")));    }

    @Test
    void lodOptionsFromJson() {
        CityGMLFormatOptions options = JsonMapping.mapper().readValue("""
                {"lodOptions": {"lods": [2, 3], "mode": "maximum", "emptyFeatures": "keepTopLevel"}}""",
                CityGMLFormatOptions.class);
        LodOptions lodOptions = options.getLodOptions().orElseThrow();
        assertEquals(Set.of(2, 3), lodOptions.getLods());
        assertEquals(LodMode.MAXIMUM, lodOptions.getMode());
        assertEquals(EmptyFeatureMode.KEEP_TOP_LEVEL, lodOptions.getEmptyFeatures());
        assertTrue(lodOptions.isUpdateExtents());
    }

    @Test
    void lodMappingFromJson() {
        CityJSONFormatOptions options = JsonMapping.mapper().readValue("""
                {"lodMapping": {"strategy": "minimum", "mappings": {"2": "2.2"}}, "lodOptions": {"lods": [2]}}""",
                CityJSONFormatOptions.class);
        LodMappingOptions lodMapping = options.getLodMapping().orElseThrow();
        assertEquals(LodMappingStrategy.MINIMUM, lodMapping.getStrategy());
        assertEquals(Map.of(2, "2.2"), lodMapping.getMappings());
        assertEquals(Set.of(2), options.getLodOptions().orElseThrow().getLods());
        assertEquals(LodMappingStrategy.MAXIMUM, new LodMappingOptions().getStrategy());

        LodMappingOptions roundTrip = JsonMapping.mapper()
                .readValue(JsonMapping.mapper().writeValueAsString(options), CityJSONFormatOptions.class)
                .getLodMapping().orElseThrow();
        assertEquals(LodMappingStrategy.MINIMUM, roundTrip.getStrategy());
        assertEquals(Map.of(2, "2.2"), roundTrip.getMappings());
    }

    private List<String> readTerrainIntersection(LodOptions lodOptions, List<Integer> surfaces, List<Integer> curves) throws Exception {
        StringBuilder geometries = new StringBuilder();
        for (int lod = 1; lod <= 4; lod++) {
            if (surfaces.contains(lod)) {
                geometries.append("""
                        <bldg:lod%1$dMultiSurface>
                          <gml:MultiSurface srsDimension="3">
                            <gml:surfaceMember>
                              <gml:Polygon>
                                <gml:exterior>
                                  <gml:LinearRing>
                                    <gml:posList>0 0 0 1 0 0 1 1 0 0 1 0 0 0 0</gml:posList>
                                  </gml:LinearRing>
                                </gml:exterior>
                              </gml:Polygon>
                            </gml:surfaceMember>
                          </gml:MultiSurface>
                        </bldg:lod%1$dMultiSurface>
                        """.formatted(lod));
            }

            if (curves.contains(lod)) {
                geometries.append("""
                        <bldg:lod%1$dTerrainIntersection>
                          <gml:MultiCurve srsDimension="3">
                            <gml:curveMember>
                              <gml:LineString><gml:posList>0 0 0 1 1 0</gml:posList></gml:LineString>
                            </gml:curveMember>
                          </gml:MultiCurve>
                        </bldg:lod%1$dTerrainIntersection>
                        """.formatted(lod));
            }
        }

        return read(new CityGMLAdapter(), "test.gml", """
                <core:CityModel xmlns:core="http://www.opengis.net/citygml/2.0"
                                xmlns:bldg="http://www.opengis.net/citygml/building/2.0"
                                xmlns:gml="http://www.opengis.net/gml">
                  <core:cityObjectMember>
                    <bldg:Building gml:id="A">%s</bldg:Building>
                  </core:cityObjectMember>
                </core:CityModel>
                """.formatted(geometries), lodOptions);
    }

    private List<String> readMaterials(LodOptions lodOptions) throws Exception {
        StringBuilder materials = new StringBuilder();
        StringBuilder solids = new StringBuilder();
        for (int lod = 1; lod <= 2; lod++) {
            materials.append("""
                    <app:surfaceDataMember>
                      <app:X3DMaterial gml:id="LOD%1$d">
                        <app:target>#S%1$d</app:target>
                      </app:X3DMaterial>
                    </app:surfaceDataMember>
                    """.formatted(lod));
            solids.append("""
                    <bldg:lod%1$dSolid>
                      <gml:Solid gml:id="S%1$d" srsDimension="3">
                        <gml:exterior>
                          <gml:CompositeSurface>
                            <gml:surfaceMember>
                              <gml:Polygon>
                                <gml:exterior>
                                  <gml:LinearRing>
                                    <gml:posList>0 0 0 1 0 0 1 1 0 0 1 0 0 0 0</gml:posList>
                                  </gml:LinearRing>
                                </gml:exterior>
                              </gml:Polygon>
                            </gml:surfaceMember>
                          </gml:CompositeSurface>
                        </gml:exterior>
                      </gml:Solid>
                    </bldg:lod%1$dSolid>
                    """.formatted(lod));
        }

        List<String> ids = new ArrayList<>();
        read(new CityGMLAdapter(), "test.gml", """
                <core:CityModel xmlns:core="http://www.opengis.net/citygml/2.0"
                                xmlns:bldg="http://www.opengis.net/citygml/building/2.0"
                                xmlns:app="http://www.opengis.net/citygml/appearance/2.0"
                                xmlns:gml="http://www.opengis.net/gml">
                  <core:cityObjectMember>
                    <bldg:Building gml:id="A">
                      <app:appearance>
                        <app:Appearance>%s</app:Appearance>
                      </app:appearance>
                      %s
                    </bldg:Building>
                  </core:cityObjectMember>
                </core:CityModel>
                """.formatted(materials, solids),
                new CityGMLFormatOptions().setLodOptions(lodOptions),
                feature -> feature.accept(new ModelWalker() {
                    @Override
                    public void visit(X3DMaterial material) {
                        assertTrue(material.hasTargets());
                        ids.add(material.getObjectId().orElseThrow());
                    }
                }));

        Collections.sort(ids);
        return ids;
    }

    private LodOptions integrationOptions(int lod) {
        return new LodOptions()
                .withLod(lod)
                .setMode(LodMode.KEEP)
                .setEmptyFeatures(EmptyFeatureMode.KEEP_TOP_LEVEL);
    }

    private List<String> read(IOAdapter adapter, String fileName, String content, LodOptions lodOptions) throws Exception {
        FormatOptions<?> formatOptions = adapter instanceof CityJSONAdapter
                ? new CityJSONFormatOptions()
                : new CityGMLFormatOptions();

        List<String> features = new ArrayList<>();
        read(adapter, fileName, content, formatOptions.setLodOptions(lodOptions),
                feature -> features.add(describe(feature)));

        Collections.sort(features);
        return features;
    }

    private List<String> readGeometryTypes(String content, LodMappingOptions lodMapping) throws Exception {
        List<String> types = new ArrayList<>();
        read(new CityJSONAdapter(), "test.city.json", content, new CityJSONFormatOptions().setLodMapping(lodMapping), feature ->
                feature.getGeometries().getAll().forEach(property -> {
                    Geometry<?> geometry = property.getObject();
                    types.add(geometry instanceof SurfaceCollection<?> surfaces
                            ? geometry.getGeometryType().name() + " (" + surfaces.getPolygons().size() + ")"
                            : geometry.getGeometryType().name());
                }));

        return types;
    }

    private void read(IOAdapter adapter, String fileName, String content, FormatOptions<?> formatOptions,
                      Consumer<Feature> consumer) throws Exception {
        Path file = tempDir.resolve(fileName);
        Files.writeString(file, content);
        adapter.initialize(adapter.getClass().getClassLoader());

        ReadOptions options = new ReadOptions()
                .setNumberOfThreads(1)
                .setTempDirectory(tempDir);
        options.getFormatOptions().set(formatOptions);

        try (FeatureReader reader = adapter.createReader(new RegularInputFile(file), options)) {
            reader.read(consumer);
        }
    }

    private String describe(Feature feature) {
        StringBuilder builder = new StringBuilder(feature.getFeatureType().getLocalName());
        feature.getObjectId().ifPresent(id -> builder.append(' ').append(id));

        SortedSet<String> lods = new TreeSet<>();
        Stream.concat(
                feature.getGeometries().getAll().stream().map(GeometryProperty::getLod),
                feature.getImplicitGeometries().getAll().stream().map(ImplicitGeometryProperty::getLod)
        ).forEach(lod -> lod.ifPresent(lods::add));
        if (!lods.isEmpty()) {
            builder.append(' ').append(lods.toString());
        }

        List<String> children = feature.getFeatures().getAll().stream()
                .map(FeatureProperty::getObject)
                .flatMap(Optional::stream)
                .map(this::describe)
                .sorted()
                .toList();
        if (!children.isEmpty()) {
            builder.append(" (").append(String.join(", ", children)).append(')');
        }

        return builder.toString();
    }
}
