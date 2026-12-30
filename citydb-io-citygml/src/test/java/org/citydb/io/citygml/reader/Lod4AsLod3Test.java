/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader;

import org.citydb.config.common.ConfigObject;
import org.citydb.core.file.input.RegularInputFile;
import org.citydb.io.citygml.CityGMLAdapter;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadOptions;
import org.citydb.io.reader.options.InputFormatOptions;
import org.citydb.model.feature.Feature;
import org.citydb.model.geometry.MultiLineString;
import org.citydb.model.geometry.SurfaceCollection;
import org.citydb.model.property.GeometryProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class Lod4AsLod3Test {
    private static final int NUMBER_OF_BUILDINGS = 2000;
    private static final String MULTI_SURFACE = """
            <gml:MultiSurface srsDimension="3">
              <gml:surfaceMember>
                <gml:Polygon>
                  <gml:exterior>
                    <gml:LinearRing>
                      <gml:posList>0 0 %1$d 1 0 %1$d 1 1 %1$d 0 1 %1$d 0 0 %1$d</gml:posList>
                    </gml:LinearRing>
                  </gml:exterior>
                </gml:Polygon>
              </gml:surfaceMember>
            </gml:MultiSurface>""";
    private static final String POLYGON = """
            <gml:Polygon srsDimension="3">
              <gml:exterior>
                <gml:LinearRing>
                  <gml:posList>0 0 %1$d 1 0 %1$d 1 1 %1$d 0 1 %1$d 0 0 %1$d</gml:posList>
                </gml:LinearRing>
              </gml:exterior>
            </gml:Polygon>""";
    private static final String SOLID_MEMBER = """
            <gml:solidMember><gml:Solid><gml:exterior><gml:CompositeSurface><gml:surfaceMember>
            %s
            </gml:surfaceMember></gml:CompositeSurface></gml:exterior></gml:Solid></gml:solidMember>""";
    private static final String CURVE = """
            <gml:LineString srsDimension="3"><gml:posList>0 0 4 1 1 4</gml:posList></gml:LineString>""";
    private static final String POINT = """
            <gml:Point srsDimension="3"><gml:pos>0 0 4</gml:pos></gml:Point>""";
    private static final String LOD3_GEOMETRY = "<frn:lod3Geometry>" + MULTI_SURFACE.formatted(3) + "</frn:lod3Geometry>";
    private static final String LOD4_IMPLICIT_WINDOW = """
            <bldg:boundedBy>
              <bldg:WallSurface>
                <bldg:opening>
                  <bldg:Window>
                    <bldg:lod4ImplicitRepresentation>
                      <core:ImplicitGeometry>
                        <core:transformationMatrix>1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1</core:transformationMatrix>
                        <core:relativeGMLGeometry>%s</core:relativeGMLGeometry>
                        <core:referencePoint>%s</core:referencePoint>
                      </core:ImplicitGeometry>
                    </bldg:lod4ImplicitRepresentation>
                  </bldg:Window>
                </bldg:opening>
              </bldg:WallSurface>
            </bldg:boundedBy>""".formatted(MULTI_SURFACE.formatted(4), POINT);

    @TempDir
    Path tempDir;

    // Every building has a LoD3 polygon at z = 3 and a LoD4 polygon at z = 4. With useLod4AsLod3,
    // the LoD4 polygon replaces the LoD3 polygon. The buildings are read with several threads,
    // which must not affect the result.
    @Test
    void lod4ReplacesLod3WithSeveralThreads() throws Exception {
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < NUMBER_OF_BUILDINGS; i++) {
            content.append("<bldg:Building gml:id=\"B").append(i).append("\">")
                    .append("<bldg:lod3MultiSurface>").append(MULTI_SURFACE.formatted(3))
                    .append("</bldg:lod3MultiSurface>")
                    .append("<bldg:lod4MultiSurface>").append(MULTI_SURFACE.formatted(4))
                    .append("</bldg:lod4MultiSurface>")
                    .append("</bldg:Building>\n");
        }

        Map<String, String> results = read(content.toString());
        Map<String, Long> counts = results.values().stream()
                .collect(Collectors.groupingBy(value -> value, Collectors.counting()));
        assertEquals(Map.of("3:z=4.0", (long) NUMBER_OF_BUILDINGS), counts);
    }

    @Test
    void singleLod4SurfaceIsConverted() throws Exception {
        assertEquals("3:z=4.0", readFurniture(POLYGON.formatted(4), false));
        assertEquals("3:z=4.0", readFurniture(POLYGON.formatted(4), true));
    }

    @Test
    void singleLod4CurveIsConverted() throws Exception {
        assertEquals("3:curves=1", readFurniture(CURVE, false));
        assertEquals("3:curves=1", readFurniture(CURVE, true));
    }

    // A point has no counterpart in LoD3. It is skipped and must not replace an existing LoD3.
    @Test
    void lod4PointDoesNotReplaceLod3() throws Exception {
        assertEquals("", readFurniture(POINT, false));
        assertEquals("3:z=3.0", readFurniture(POINT, true));
    }

    // Only one of the LoD4 geometries fits into the LoD3 multi-surface of the plant cover.
    @Test
    void lod4MultiSolidDoesNotReplaceLod4MultiSurface() throws Exception {
        assertEquals(Map.of("P", "3:z=4.0"), read("<veg:PlantCover gml:id=\"P\">"
                + "<veg:lod3MultiSurface>" + MULTI_SURFACE.formatted(3) + "</veg:lod3MultiSurface>"
                + "<veg:lod4MultiSurface>" + MULTI_SURFACE.formatted(4) + "</veg:lod4MultiSurface>"
                + "<veg:lod4MultiSolid><gml:MultiSolid>"
                + SOLID_MEMBER.formatted(POLYGON.formatted(5))
                + SOLID_MEMBER.formatted(POLYGON.formatted(6))
                + "</gml:MultiSolid></veg:lod4MultiSolid></veg:PlantCover>"));
    }

    // LoD4 implicit geometries of windows are not supported in LoD3. The window is removed but the
    // building must be kept together with an existing LoD3.
    @Test
    void buildingWithUnsupportedLod4IsKept() throws Exception {
        assertEquals(Map.of("A", "", "B", "3:z=3.0"), read("<bldg:Building gml:id=\"A\">"
                + LOD4_IMPLICIT_WINDOW + "</bldg:Building>\n"
                + "<bldg:Building gml:id=\"B\"><bldg:lod3MultiSurface>" + MULTI_SURFACE.formatted(3)
                + "</bldg:lod3MultiSurface>" + LOD4_IMPLICIT_WINDOW + "</bldg:Building>"));
    }

    @Test
    void lod4TerrainIntersectionCurveDoesNotReplaceLod3() throws Exception {
        String curve = "<bldg:lod%1$dTerrainIntersection><gml:MultiCurve>%2$s</gml:MultiCurve></bldg:lod%1$dTerrainIntersection>";
        String member = "<gml:curveMember>" + CURVE + "</gml:curveMember>";
        String lod3Curve = curve.formatted(3, member + member);
        String lod4Curve = curve.formatted(4, member);
        String lod3 = "<bldg:lod3MultiSurface>" + MULTI_SURFACE.formatted(3) + "</bldg:lod3MultiSurface>";
        String lod4 = "<bldg:lod4MultiSurface>" + MULTI_SURFACE.formatted(4) + "</bldg:lod4MultiSurface>";

        assertEquals(Map.of("A", "3:z=3.0", "B", "3:curves=2,3:z=3.0", "C", "3:curves=1", "D", "3:curves=1,3:z=4.0"),
                read("<bldg:Building gml:id=\"A\">" + lod3 + lod4Curve + "</bldg:Building>"
                        + "<bldg:Building gml:id=\"B\">" + lod3 + lod3Curve + lod4Curve + "</bldg:Building>"
                        + "<bldg:Building gml:id=\"C\">" + lod4Curve + "</bldg:Building>"
                        + "<bldg:Building gml:id=\"D\">" + lod3 + lod4 + lod3Curve + lod4Curve + "</bldg:Building>"));
    }

    private String readFurniture(String lod4Geometry, boolean withLod3) throws Exception {
        return read("<frn:CityFurniture gml:id=\"F\">" + (withLod3 ? LOD3_GEOMETRY : "")
                + "<frn:lod4Geometry>" + lod4Geometry + "</frn:lod4Geometry></frn:CityFurniture>").get("F");
    }

    private Map<String, String> read(String cityObjects) throws Exception {
        Path file = tempDir.resolve("lod4.gml");
        Files.writeString(file, """
                <?xml version="1.0" encoding="UTF-8"?>
                <core:CityModel xmlns:core="http://www.opengis.net/citygml/2.0"
                                xmlns:bldg="http://www.opengis.net/citygml/building/2.0"
                                xmlns:frn="http://www.opengis.net/citygml/cityfurniture/2.0"
                                xmlns:veg="http://www.opengis.net/citygml/vegetation/2.0"
                                xmlns:gml="http://www.opengis.net/gml">
                """ + cityObjects.replaceAll("<(bldg:Building|frn:CityFurniture|veg:PlantCover) ",
                        "<core:cityObjectMember>$0")
                .replaceAll("</(bldg:Building|frn:CityFurniture|veg:PlantCover)>",
                        "$0</core:cityObjectMember>")
                + "</core:CityModel>");

        CityGMLAdapter adapter = new CityGMLAdapter();
        adapter.initialize(CityGMLAdapter.class.getClassLoader());

        ReadOptions options = new ReadOptions()
                .setNumberOfThreads(8)
                .setTempDirectory(tempDir)
                .setFormatOptions(ConfigObject.<InputFormatOptions>of(new CityGMLFormatOptions()
                        .setUseLod4AsLod3(true)));

        Map<String, String> results = new ConcurrentHashMap<>();
        try (FeatureReader reader = adapter.createReader(new RegularInputFile(file), options)) {
            reader.read(feature -> results.put(feature.getObjectId().orElseThrow(), describe(feature)));
        }

        return results;
    }

    private String describe(Feature feature) {
        List<String> geometries = feature.getGeometries().getAll().stream()
                .map(property -> property.getLod().orElse("-") + ":" + describe(property))
                .sorted()
                .toList();
        return String.join(",", geometries);
    }

    private String describe(GeometryProperty property) {
        if (property.getObject() instanceof SurfaceCollection<?> collection) {
            return collection.getPolygons().stream()
                    .map(polygon -> "z=" + polygon.getExteriorRing().getPoints().get(0).getZ())
                    .collect(Collectors.joining(";"));
        } else if (property.getObject() instanceof MultiLineString multiLineString) {
            return "curves=" + multiLineString.getLineStrings().size();
        } else {
            return "?";
        }
    }
}
