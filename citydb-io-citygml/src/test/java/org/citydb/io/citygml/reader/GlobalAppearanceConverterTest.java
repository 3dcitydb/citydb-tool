/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader;

import org.citydb.core.cache.PersistentMapStore;
import org.citydb.core.file.input.RegularInputFile;
import org.citydb.io.citygml.CityGMLAdapter;
import org.citydb.io.citygml.reader.options.LodOptions;
import org.citydb.io.citygml.reader.preprocess.CityGMLPreprocessor;
import org.citydb.io.citygml.reader.preprocess.GlobalAppearanceConverter;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadOptions;
import org.citydb.model.appearance.Appearance;
import org.citydb.model.appearance.ParameterizedTexture;
import org.citydb.model.appearance.SurfaceDataProperty;
import org.citydb.model.appearance.X3DMaterial;
import org.citydb.model.feature.Feature;
import org.citydb.model.walker.ModelWalker;
import org.citygml4j.core.model.core.AbstractCityObject;
import org.citygml4j.core.model.core.AbstractFeature;
import org.citygml4j.core.visitor.ObjectWalker;
import org.citygml4j.xml.CityGMLContext;
import org.citygml4j.xml.reader.CityGMLReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class GlobalAppearanceConverterTest {
    private static final String COORDINATES = "[0.0 0.0, 1.0 0.0, 1.0 1.0, 0.0 0.5]";
    private static final String REVERSED_COORDINATES = "[0.0 0.5, 1.0 1.0, 1.0 0.0, 0.0 0.0]";

    @TempDir
    Path tempDir;

    private Path file;

    @BeforeEach
    void setUp() throws Exception {
        file = tempDir.resolve("test.gml");
        Files.write(tempDir.resolve("texture.png"), new byte[]{1});
    }

    @Test
    void materialSharedByTwoThemes() throws Exception {
        String original = appearance("a", material("P"));
        String link = appearance("b", link("material"));
        Map<String, List<String>> expected = Map.of("a", List.of("P"), "b", List.of("P"));

        write(building(lod(2, polygon("P"))), original, link);
        assertEquals(expected, read(options()));

        write(building(lod(2, polygon("P"))), link, original);
        assertEquals(expected, read(options()));
    }

    @Test
    void textureSharedByTwoThemes() throws Exception {
        String original = appearance("a", texture("P"));
        String link = appearance("b", link("texture"));
        Map<String, List<String>> expected = Map.of("a", List.of(COORDINATES), "b", List.of(COORDINATES));

        write(building(lod(2, polygon("P"))), original, link);
        assertEquals(expected, read(options()));

        write(building(lod(2, polygon("P"))), link, original);
        assertEquals(expected, read(options()));
    }

    @Test
    void textureOfReversedPolygonSharedByTwoThemes() throws Exception {
        write(building(lod(2, reversedPolygon("P"))),
                appearance("a", texture("P")), appearance("b", link("texture")));
        assertEquals(Map.of("a", List.of(REVERSED_COORDINATES), "b", List.of(REVERSED_COORDINATES)), read(options()));
    }

    @Test
    void textureOfReversedPolygonAfterPrepass() throws Exception {
        write(building(lod(2, reversedPolygon("P"))), appearance("a", texture("P")));
        Map<String, List<String>> expected = Map.of("a", List.of(REVERSED_COORDINATES));

        try (FeatureReader reader = createReader(options())) {
            Map<String, List<String>> prepass = new HashMap<>();
            reader.prepass(feature -> collect(feature, prepass));
            assertEquals(expected, prepass);

            Map<String, List<String>> result = new HashMap<>();
            reader.read(feature -> collect(feature, result));
            assertEquals(expected, result);
        }
    }

    @Test
    void lodFilterRemovesSharedTextureFromAllThemes() throws Exception {
        write(building(lod(2, polygon("P")) + lod(3, polygon("Q"))),
                appearance("a", texture("P")), appearance("b", link("texture")));

        ReadOptions options = options();
        options.getFormatOptions().set(new CityGMLFormatOptions().setLodOptions(new LodOptions().withLod(3)));
        assertEquals(Map.of(), read(options));
    }

    // The LoD3 geometry references the LoD2 polygon, which is copied together with its textures.
    @Test
    void crossLodReferenceCopiesSharedTextureForAllThemes() throws Exception {
        write(building(lod(2, polygon("P")) + lod(3, "<gml:surfaceMember xlink:href=\"#P\"/>")),
                appearance("a", texture("P")), appearance("b", link("texture")));

        Map<String, List<String>> result = read(options());
        assertEquals(Set.of("a", "b"), result.keySet());
        assertEquals(List.of(COORDINATES, COORDINATES), result.get("a"));
        assertEquals(List.of(COORDINATES, COORDINATES), result.get("b"));
    }

    @Test
    void childModeAssignsTargetsToEachChild() throws Exception {
        write(building(buildingPart("part1", "P") + buildingPart("part2", "Q")),
                appearance("a", material("P", "Q") + texture("P", "Q")));

        CityGMLReaderFactory factory = CityGMLReaderFactory.newInstance(CityGMLContext.newInstance(),
                options(), new CityGMLFormatOptions());
        AbstractFeature building;
        try (PersistentMapStore store = PersistentMapStore.builder().tempDirectory(tempDir).build();
             CityGMLReader reader = factory.createReader(new RegularInputFile(file), factory.createInputFactory(),
                     "Appearance")) {
            CityGMLPreprocessor preprocessor = new CityGMLPreprocessor(store)
                    .setGlobalAppearanceMode(GlobalAppearanceConverter.Mode.CHILD)
                    .setNumberOfThreads(1);
            preprocessor.processGlobalObjects(new RegularInputFile(file), factory);
            building = reader.next();
            preprocessor.process(building, 0);
        }

        Map<String, Set<String>> targets = new HashMap<>();
        building.accept(new ObjectWalker() {
            @Override
            public void visit(org.citygml4j.core.model.appearance.X3DMaterial material) {
                material.getTargets().forEach(target -> add(material, "material " + target.getHref()));
            }

            @Override
            public void visit(org.citygml4j.core.model.appearance.ParameterizedTexture texture) {
                texture.getTextureParameterizations().forEach(property ->
                        add(texture, "texture " + property.getObject().getTarget().getHref()));
            }

            private void add(org.citygml4j.core.model.appearance.AbstractSurfaceData surfaceData, String target) {
                targets.computeIfAbsent(surfaceData.getParent(AbstractCityObject.class).getId(),
                        v -> new HashSet<>()).add(target);
            }
        });

        assertEquals(Map.of("part1", Set.of("material #P", "texture #P"),
                "part2", Set.of("material #Q", "texture #Q")), targets);
    }

    // The appearances are only processed in the order of the file with a single thread.
    private ReadOptions options() {
        return new ReadOptions()
                .setTempDirectory(tempDir)
                .setNumberOfThreads(1);
    }

    private FeatureReader createReader(ReadOptions options) throws Exception {
        CityGMLAdapter adapter = new CityGMLAdapter();
        adapter.initialize(CityGMLAdapter.class.getClassLoader());
        return adapter.createReader(new RegularInputFile(file), options);
    }

    private Map<String, List<String>> read(ReadOptions options) throws Exception {
        Map<String, List<String>> result = new HashMap<>();
        try (FeatureReader reader = createReader(options)) {
            reader.read(feature -> collect(feature, result));
        }

        return result;
    }

    // Collects the target IDs of materials and the texture coordinates of textures per theme.
    private void collect(Feature feature, Map<String, List<String>> result) {
        feature.accept(new ModelWalker() {
            @Override
            public void visit(Appearance appearance) {
                List<String> values = result.computeIfAbsent(appearance.getTheme().orElse(null),
                        v -> new ArrayList<>());
                for (SurfaceDataProperty property : appearance.getSurfaceData()) {
                    if (property.getObject().orElse(null) instanceof X3DMaterial material) {
                        material.getTargets().forEach(target -> values.add(target.getObjectId().orElse(null)));
                    } else if (property.getObject().orElse(null) instanceof ParameterizedTexture texture) {
                        texture.getTextureCoordinates().values().forEach(coordinates -> values.add(coordinates.stream()
                                .map(coordinate -> coordinate.getS() + " " + coordinate.getT())
                                .toList().toString()));
                    }
                }
            }
        });
    }

    private void write(String building, String... appearances) throws Exception {
        Files.writeString(file, """
                <core:CityModel xmlns:core="http://www.opengis.net/citygml/2.0"
                                xmlns:bldg="http://www.opengis.net/citygml/building/2.0"
                                xmlns:app="http://www.opengis.net/citygml/appearance/2.0"
                                xmlns:xlink="http://www.w3.org/1999/xlink"
                                xmlns:gml="http://www.opengis.net/gml">
                  <core:cityObjectMember>%s</core:cityObjectMember>
                  %s
                </core:CityModel>
                """.formatted(building, String.join("\n", appearances)));
    }

    private String building(String content) {
        return "<bldg:Building gml:id=\"building\">" + content + "</bldg:Building>";
    }

    private String buildingPart(String id, String polygonId) {
        return """
                <bldg:consistsOfBuildingPart>
                  <bldg:BuildingPart gml:id="%s">%s</bldg:BuildingPart>
                </bldg:consistsOfBuildingPart>
                """.formatted(id, lod(2, polygon(polygonId)));
    }

    private String lod(int lod, String members) {
        return """
                <bldg:lod%1$dMultiSurface>
                  <gml:MultiSurface srsDimension="3">%2$s</gml:MultiSurface>
                </bldg:lod%1$dMultiSurface>
                """.formatted(lod, members);
    }

    private String polygon(String id) {
        return "<gml:surfaceMember>" + surface(id) + "</gml:surfaceMember>";
    }

    private String reversedPolygon(String id) {
        return """
                <gml:surfaceMember>
                  <gml:OrientableSurface orientation="-">
                    <gml:baseSurface>%s</gml:baseSurface>
                  </gml:OrientableSurface>
                </gml:surfaceMember>
                """.formatted(surface(id));
    }

    private String surface(String id) {
        return """
                <gml:Polygon gml:id="%1$s">
                  <gml:exterior>
                    <gml:LinearRing gml:id="%1$s_ring">
                      <gml:posList>0 0 0 9 0 0 9 9 0 0 0 0</gml:posList>
                    </gml:LinearRing>
                  </gml:exterior>
                </gml:Polygon>
                """.formatted(id);
    }

    private String appearance(String theme, String surfaceData) {
        return """
                <app:appearanceMember>
                  <app:Appearance>
                    <app:theme>%s</app:theme>
                    %s
                  </app:Appearance>
                </app:appearanceMember>
                """.formatted(theme, surfaceData);
    }

    private String link(String id) {
        return "<app:surfaceDataMember xlink:href=\"#" + id + "\"/>";
    }

    private String material(String... polygonIds) {
        StringBuilder targets = new StringBuilder();
        for (String id : polygonIds) {
            targets.append("<app:target>#").append(id).append("</app:target>");
        }

        return """
                <app:surfaceDataMember>
                  <app:X3DMaterial gml:id="material">
                    <app:diffuseColor>1 0 0</app:diffuseColor>
                    %s
                  </app:X3DMaterial>
                </app:surfaceDataMember>
                """.formatted(targets);
    }

    private String texture(String... polygonIds) {
        StringBuilder targets = new StringBuilder();
        for (String id : polygonIds) {
            targets.append("""
                    <app:target uri="#%1$s">
                      <app:TexCoordList>
                        <app:textureCoordinates ring="#%1$s_ring">0 0 1 0 1 1 0 0.5</app:textureCoordinates>
                      </app:TexCoordList>
                    </app:target>
                    """.formatted(id));
        }

        return """
                <app:surfaceDataMember>
                  <app:ParameterizedTexture gml:id="texture">
                    <app:imageURI>texture.png</app:imageURI>
                    %s
                  </app:ParameterizedTexture>
                </app:surfaceDataMember>
                """.formatted(targets);
    }
}
