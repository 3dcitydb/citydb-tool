/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.writer;

import org.citydb.config.common.ConfigObject;
import org.citydb.core.file.input.RegularInputFile;
import org.citydb.core.file.output.RegularOutputFile;
import org.citydb.io.IOAdapter;
import org.citydb.io.citygml.CityGMLAdapter;
import org.citydb.io.citygml.CityJSONAdapter;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadOptions;
import org.citydb.io.writer.FeatureWriter;
import org.citydb.io.writer.WriteOptions;
import org.citydb.io.writer.options.OutputFormatOptions;
import org.citydb.model.appearance.ParameterizedTexture;
import org.citydb.model.appearance.TextureCoordinate;
import org.citydb.model.feature.Feature;
import org.citydb.model.geometry.LinearRing;
import org.citydb.model.geometry.Polygon;
import org.citydb.model.walker.ModelWalker;
import org.citygml4j.core.model.CityGMLVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that polygons reversed by an orientable surface keep their orientation and texture coordinates when they are
 * exported and imported again.
 */
class ReversedPolygonTest {
    private static final String EXTERIOR = "0 0 0 9 0 0 9 0 5 0 0 0";
    private static final String INTERIOR = "5 0 1 8 0 3 8 0 1 5 0 1";
    private static final String POLYGON = """
            <gml:Polygon gml:id="P">
              <gml:exterior><gml:LinearRing gml:id="P_0"><gml:posList>%s</gml:posList></gml:LinearRing></gml:exterior>
              <gml:interior><gml:LinearRing gml:id="P_1"><gml:posList>%s</gml:posList></gml:LinearRing></gml:interior>
            </gml:Polygon>""".formatted(EXTERIOR, INTERIOR);
    private static final String TRIANGULATED_SURFACE = """
            <gml:TriangulatedSurface gml:id="P"><gml:trianglePatches><gml:Triangle><gml:exterior>
              <gml:LinearRing gml:id="P_0"><gml:posList>%s</gml:posList></gml:LinearRing>
            </gml:exterior></gml:Triangle></gml:trianglePatches></gml:TriangulatedSurface>""".formatted(EXTERIOR);
    private static final String REFERENCE = "<gml:surfaceMember xlink:href=\"#P\"/>";
    private static final String REVERSED_REFERENCE = member("""
            <gml:OrientableSurface orientation="-"><gml:baseSurface xlink:href="#P"/></gml:OrientableSurface>""");

    private static final String EXTERIOR_TEXTURE = "0 0 1 0 1 0.5 0 0";
    private static final String INTERIOR_TEXTURE = "0.5 0.125 0.875 0.25 0.875 0.125 0.5 0.125";

    @TempDir
    private Path tempDir;

    private enum Format {
        CITYGML_3, CITYGML_2, CITYGML_1, CITYJSON
    }

    @ParameterizedTest
    @EnumSource
    void polygon(Format format) throws Exception {
        assertRoundTrip(format, true, multiSurface(member(POLYGON)));
    }

    @ParameterizedTest
    @EnumSource
    void reversedPolygon(Format format) throws Exception {
        assertRoundTrip(format, true, multiSurface(member(reversed(POLYGON))));
    }

    @ParameterizedTest
    @EnumSource
    void reversedCompositeSurface(Format format) throws Exception {
        assertRoundTrip(format, true, multiSurface(member(reversed(
                "<gml:CompositeSurface>" + member(POLYGON) + "</gml:CompositeSurface>"))));
    }

    @ParameterizedTest
    @EnumSource
    void reversedPolygonInSolid(Format format) throws Exception {
        assertRoundTrip(format, true, property("lod2Solid", """
                <gml:Solid srsDimension="3"><gml:exterior><gml:CompositeSurface>%s</gml:CompositeSurface></gml:exterior></gml:Solid>
                """.formatted(member(reversed(POLYGON)))));
    }

    @ParameterizedTest
    @EnumSource
    void reversedTriangulatedSurface(Format format) throws Exception {
        assertRoundTrip(format, false, multiSurface(member(reversed(TRIANGULATED_SURFACE))));
    }

    @ParameterizedTest
    @EnumSource
    void polygonWithReversedReference(Format format) throws Exception {
        assertRoundTrip(format, true, multiSurface(member(POLYGON)) + buildingPart(REVERSED_REFERENCE));
    }

    @ParameterizedTest
    @EnumSource
    void reversedPolygonWithReference(Format format) throws Exception {
        assertRoundTrip(format, true, multiSurface(member(reversed(POLYGON))) + buildingPart(REFERENCE));
    }

    @Test
    void writesOriginalOrderInOrientableSurface() throws Exception {
        List<Feature> features = read(new CityGMLAdapter(), writeInput(true, building(multiSurface(member(reversed(POLYGON))))));
        String output = Files.readString(write(Format.CITYGML_2, features)).replaceAll("\\.0\\b", "");
        for (String expected : List.of("orientation=\"-\"", EXTERIOR, INTERIOR, EXTERIOR_TEXTURE, INTERIOR_TEXTURE)) {
            assertTrue(output.contains(expected), expected + " not found in " + output);
        }
    }

    private void assertRoundTrip(Format format, boolean hasInterior, String content) throws Exception {
        assertRoundTrip(format, read(new CityGMLAdapter(), writeInput(hasInterior, building(content))));
    }

    private void assertRoundTrip(Format format, List<Feature> features) throws Exception {
        List<String> expected = getRings(features);
        assertTrue(!expected.isEmpty() && expected.stream().noneMatch(ring -> ring.contains("null")), expected::toString);

        Path output = write(format, features);
        List<String> actual = getRings(read(getAdapter(format), output));
        assertEquals(expected, actual, Files.readString(output));
    }

    private List<String> getRings(List<Feature> features) {
        Map<LinearRing, List<TextureCoordinate>> textures = new IdentityHashMap<>();
        List<String> rings = new ArrayList<>();
        for (Feature feature : features) {
            feature.accept(new ModelWalker() {
                @Override
                public void visit(ParameterizedTexture texture) {
                    textures.putAll(texture.getTextureCoordinates());
                    super.visit(texture);
                }
            });
            feature.accept(new ModelWalker() {
                @Override
                public void visit(Polygon polygon) {
                    addRing(polygon.getExteriorRing());
                    polygon.getInteriorRings().forEach(this::addRing);
                    super.visit(polygon);
                }

                private void addRing(LinearRing ring) {
                    StringBuilder builder = new StringBuilder();
                    List<TextureCoordinate> coordinates = textures.get(ring);
                    for (int i = 0; i < ring.getPoints().size(); i++) {
                        TextureCoordinate coordinate = coordinates != null ? coordinates.get(i) : null;
                        builder.append("(%s %s | %s) ".formatted(
                                ring.getPoints().get(i).getX(),
                                ring.getPoints().get(i).getZ(),
                                coordinate != null ? coordinate.getS() + " " + coordinate.getT() : null));
                    }

                    rings.add(builder.toString());
                }
            });
        }

        return rings.stream().sorted().toList();
    }

    private Path writeInput(boolean hasInterior, String content) throws Exception {
        String interiorTexture = hasInterior ?
                "<app:textureCoordinates ring=\"#P_1\">" + INTERIOR_TEXTURE + "</app:textureCoordinates>" :
                "";
        // CityJSON only supports textures of the front side, which is the back side of a reversed polygon.
        String textures = Stream.of(true, false).map(isFront -> """
                <app:surfaceDataMember><app:ParameterizedTexture>
                  <app:isFront>%s</app:isFront>
                  <app:imageURI>http://localhost/texture.png</app:imageURI>
                  <app:target uri="#P"><app:TexCoordList>
                    <app:textureCoordinates ring="#P_0">%s</app:textureCoordinates>%s
                  </app:TexCoordList></app:target>
                </app:ParameterizedTexture></app:surfaceDataMember>
                """.formatted(isFront, EXTERIOR_TEXTURE, interiorTexture)).collect(Collectors.joining());
        return Files.writeString(tempDir.resolve("input.gml"), """
                <core:CityModel xmlns:core="http://www.opengis.net/citygml/2.0"
                                xmlns:app="http://www.opengis.net/citygml/appearance/2.0"
                                xmlns:bldg="http://www.opengis.net/citygml/building/2.0"
                                xmlns:xlink="http://www.w3.org/1999/xlink"
                                xmlns:gml="http://www.opengis.net/gml">
                  <core:cityObjectMember>%s</core:cityObjectMember>
                  <app:appearanceMember><app:Appearance><app:theme>theme</app:theme>%s</app:Appearance></app:appearanceMember>
                </core:CityModel>
                """.formatted(content, textures));
    }

    private List<Feature> read(IOAdapter adapter, Path file) throws Exception {
        adapter.initialize(getClass().getClassLoader());
        List<Feature> features = new CopyOnWriteArrayList<>();
        try (FeatureReader reader = adapter.createReader(new RegularInputFile(file),
                new ReadOptions().setTempDirectory(tempDir).setNumberOfThreads(1))) {
            reader.read(features::add);
        }

        return features;
    }

    private Path write(Format format, List<Feature> features) throws Exception {
        OutputFormatOptions formatOptions = switch (format) {
            case CITYGML_3 -> new CityGMLFormatOptions().setVersion(CityGMLVersion.v3_0);
            case CITYGML_2 -> new CityGMLFormatOptions().setVersion(CityGMLVersion.v2_0);
            case CITYGML_1 -> new CityGMLFormatOptions().setVersion(CityGMLVersion.v1_0);
            case CITYJSON -> new CityJSONFormatOptions().setJsonLines(false);
        };

        IOAdapter adapter = getAdapter(format);
        adapter.initialize(getClass().getClassLoader());
        WriteOptions options = new WriteOptions()
                .setTempDirectory(tempDir)
                .setFormatOptions(ConfigObject.of(formatOptions));

        Path output = tempDir.resolve(format == Format.CITYJSON ? "output.json" : "output.gml");
        try (RegularOutputFile outputFile = new RegularOutputFile(output);
             FeatureWriter writer = adapter.createWriter(outputFile, options)) {
            for (Feature feature : features) {
                writer.write(feature).get();
            }
        }

        return output;
    }

    private IOAdapter getAdapter(Format format) {
        return format == Format.CITYJSON ? new CityJSONAdapter() : new CityGMLAdapter();
    }

    private static String building(String content) {
        return "<bldg:Building>" + content + "</bldg:Building>";
    }

    private static String buildingPart(String members) {
        return "<bldg:consistsOfBuildingPart><bldg:BuildingPart>" + multiSurface(members)
                + "</bldg:BuildingPart></bldg:consistsOfBuildingPart>";
    }

    private static String multiSurface(String members) {
        return property("lod2MultiSurface", "<gml:MultiSurface srsDimension=\"3\">" + members + "</gml:MultiSurface>");
    }

    private static String property(String name, String geometry) {
        return "<bldg:" + name + ">" + geometry + "</bldg:" + name + ">";
    }

    private static String member(String surface) {
        return "<gml:surfaceMember>" + surface + "</gml:surfaceMember>";
    }

    private static String reversed(String surface) {
        return "<gml:OrientableSurface orientation=\"-\"><gml:baseSurface>" + surface
                + "</gml:baseSurface></gml:OrientableSurface>";
    }
}
