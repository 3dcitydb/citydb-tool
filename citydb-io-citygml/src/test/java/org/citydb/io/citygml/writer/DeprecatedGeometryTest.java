/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.writer;

import org.citydb.config.common.ConfigObject;
import org.citydb.core.file.input.RegularInputFile;
import org.citydb.core.file.output.RegularOutputFile;
import org.citydb.io.citygml.CityGMLAdapter;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadOptions;
import org.citydb.io.writer.FeatureWriter;
import org.citydb.io.writer.WriteOptions;
import org.citydb.io.writer.options.OutputFormatOptions;
import org.citydb.model.feature.Feature;
import org.citygml4j.core.model.CityGMLVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks CityGML 2.0 and 1.0 exports of geometries stored in properties without a counterpart in CityGML 3.0.
 */
class DeprecatedGeometryTest {
    private static final String MULTI_SURFACE = """
            <gml:MultiSurface srsDimension="3"><gml:surfaceMember><gml:Polygon><gml:exterior><gml:LinearRing>
              <gml:posList>0 0 0 1 0 0 1 1 0 0 0 0</gml:posList>
            </gml:LinearRing></gml:exterior></gml:Polygon></gml:surfaceMember></gml:MultiSurface>""";
    private static final String MULTI_CURVE = """
            <gml:MultiCurve srsDimension="3"><gml:curveMember><gml:LineString>
              <gml:posList>0 0 0 1 0 0</gml:posList>
            </gml:LineString></gml:curveMember></gml:MultiCurve>""";
    private static final String IMPLICIT_GEOMETRY = """
            <core:ImplicitGeometry>
              <core:transformationMatrix>1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1</core:transformationMatrix>
              %s
              <core:referencePoint>
                <gml:Point srsDimension="3"><gml:pos>1 2 3</gml:pos></gml:Point>
              </core:referencePoint>
            </core:ImplicitGeometry>""";
    private static final String TEMPLATE = """
            <core:relativeGMLGeometry>%s</core:relativeGMLGeometry>""".formatted(
            MULTI_SURFACE.replaceFirst("MultiSurface", "MultiSurface gml:id=\"template\""));
    private static final String TEMPLATE_REFERENCE = "<core:relativeGMLGeometry xlink:href=\"#template\"/>";

    @TempDir
    private Path tempDir;

    @ParameterizedTest
    @CsvSource({
            "frn:CityFurniture, frn:lod4ImplicitRepresentation",
            "gen:GenericCityObject, gen:lod0ImplicitRepresentation",
            "gen:GenericCityObject, gen:lod4ImplicitRepresentation",
            "veg:SolitaryVegetationObject, veg:lod4ImplicitRepresentation",
            "bldg:Building/bldg:outerBuildingInstallation/bldg:BuildingInstallation, bldg:lod4ImplicitRepresentation",
            "bldg:Building/bldg:interiorRoom/bldg:Room/bldg:interiorFurniture/bldg:BuildingFurniture, bldg:lod4ImplicitRepresentation",
            "bldg:Building/bldg:boundedBy/bldg:WallSurface/bldg:opening/bldg:Door, bldg:lod3ImplicitRepresentation",
            "bldg:Building/bldg:boundedBy/bldg:WallSurface/bldg:opening/bldg:Window, bldg:lod4ImplicitRepresentation",
            "brid:Bridge/brid:outerBridgeConstruction/brid:BridgeConstructionElement, brid:lod4ImplicitRepresentation",
            "brid:Bridge/brid:outerBridgeInstallation/brid:BridgeInstallation, brid:lod4ImplicitRepresentation",
            "brid:Bridge/brid:interiorBridgeRoom/brid:BridgeRoom/brid:interiorFurniture/brid:BridgeFurniture, brid:lod4ImplicitRepresentation",
            "tun:Tunnel/tun:outerTunnelInstallation/tun:TunnelInstallation, tun:lod4ImplicitRepresentation",
            "tun:Tunnel/tun:interiorHollowSpace/tun:HollowSpace/tun:interiorFurniture/tun:TunnelFurniture, tun:lod4ImplicitRepresentation"
    })
    void exportsImplicitGeometryAsOnlyGeometry(String path, String property) throws Exception {
        assertExported(CityGMLVersion.v2_0, path, property);
    }

    @ParameterizedTest
    @CsvSource({
            "bldg:Building, bldg:lod1MultiSurface",
            "bldg:Building, bldg:lod4MultiSurface",
            "bldg:Building, bldg:lod4MultiCurve",
            "bldg:Building, bldg:lod4TerrainIntersection",
            "bldg:Building/bldg:outerBuildingInstallation/bldg:BuildingInstallation, bldg:lod2Geometry",
            "bldg:Building/bldg:outerBuildingInstallation/bldg:BuildingInstallation, bldg:lod4Geometry",
            "bldg:Building/bldg:interiorRoom/bldg:Room, bldg:lod4MultiSurface",
            "bldg:Building/bldg:interiorRoom/bldg:Room/bldg:interiorFurniture/bldg:BuildingFurniture, bldg:lod4Geometry",
            "bldg:Building/bldg:interiorRoom/bldg:Room/bldg:interiorFurniture/bldg:BuildingFurniture, bldg:lod4ImplicitRepresentation",
            "bldg:Building/bldg:boundedBy/bldg:WallSurface, bldg:lod4MultiSurface",
            "bldg:Building/bldg:boundedBy/bldg:WallSurface/bldg:opening/bldg:Door, bldg:lod4MultiSurface",
            "frn:CityFurniture, frn:lod1Geometry",
            "frn:CityFurniture, frn:lod4Geometry",
            "frn:CityFurniture, frn:lod4TerrainIntersection",
            "frn:CityFurniture, frn:lod4ImplicitRepresentation",
            "gen:GenericCityObject, gen:lod0Geometry",
            "gen:GenericCityObject, gen:lod4Geometry",
            "gen:GenericCityObject, gen:lod0ImplicitRepresentation",
            "veg:SolitaryVegetationObject, veg:lod4Geometry",
            "veg:SolitaryVegetationObject, veg:lod4ImplicitRepresentation",
            "veg:PlantCover, veg:lod1MultiSurface",
            "veg:PlantCover, veg:lod4MultiSurface",
            "tran:Road, tran:lod1MultiSurface",
            "tran:Road, tran:lod4MultiSurface",
            "wtr:WaterBody, wtr:lod1MultiCurve",
            "wtr:WaterBody, wtr:lod1MultiSurface"
    })
    void exportsGeometryToCityGML1(String path, String property) throws Exception {
        assertExported(CityGMLVersion.v1_0, path, property);
    }

    @Test
    void exportsGroupGeometryToCityGML1() throws Exception {
        String output = export(CityGMLVersion.v1_0, "<frn:CityFurniture gml:id=\"member\"/>",
                "<grp:CityObjectGroup><grp:groupMember xlink:href=\"#member\"/><grp:geometry>" + MULTI_SURFACE
                        + "</grp:geometry></grp:CityObjectGroup>");
        assertTrue(output.contains("posList"), output);
    }

    // CityGML 1.0 has no implicit geometries for building installations, so the furniture must contain the template.
    @Test
    void keepsTemplateSharedWithBuildingInstallation() throws Exception {
        String output = export(CityGMLVersion.v1_0, "<bldg:Building>"
                + nested("bldg:outerBuildingInstallation/bldg:BuildingInstallation/bldg:lod4ImplicitRepresentation",
                IMPLICIT_GEOMETRY.formatted(TEMPLATE))
                + nested("bldg:interiorRoom/bldg:Room/bldg:interiorFurniture/bldg:BuildingFurniture/bldg:lod4ImplicitRepresentation",
                IMPLICIT_GEOMETRY.formatted(TEMPLATE_REFERENCE))
                + "</bldg:Building>");
        assertTrue(output.contains("posList"), output);
    }

    private void assertExported(CityGMLVersion version, String path, String property) throws Exception {
        String geometry = MULTI_SURFACE;
        if (property.endsWith("ImplicitRepresentation")) {
            geometry = IMPLICIT_GEOMETRY.formatted(TEMPLATE);
        } else if (property.endsWith("MultiCurve") || property.endsWith("TerrainIntersection")) {
            geometry = MULTI_CURVE;
        }

        String output = export(version, nested(path + "/" + property, geometry));
        assertTrue(output.contains(property.substring(property.indexOf(':')) + ">"), output);
        assertTrue(output.contains("posList"), output);
    }

    private String nested(String path, String content) {
        String[] elements = path.split("/");
        for (int i = elements.length - 1; i >= 0; i--) {
            content = "<" + elements[i] + ">" + content + "</" + elements[i] + ">";
            // Avoids an error in citygml4j for hollow spaces that have furniture but no installations.
            if (elements[i].equals("tun:interiorFurniture")) {
                content += "<tun:hollowSpaceInstallation><tun:IntTunnelInstallation/></tun:hollowSpaceInstallation>";
            }
        }

        return content;
    }

    private String export(CityGMLVersion version, String... cityObjects) throws Exception {
        Path input = tempDir.resolve("input.gml");
        Files.writeString(input, """
                <core:CityModel xmlns:core="http://www.opengis.net/citygml/2.0"
                                xmlns:bldg="http://www.opengis.net/citygml/building/2.0"
                                xmlns:brid="http://www.opengis.net/citygml/bridge/2.0"
                                xmlns:frn="http://www.opengis.net/citygml/cityfurniture/2.0"
                                xmlns:gen="http://www.opengis.net/citygml/generics/2.0"
                                xmlns:grp="http://www.opengis.net/citygml/cityobjectgroup/2.0"
                                xmlns:tran="http://www.opengis.net/citygml/transportation/2.0"
                                xmlns:tun="http://www.opengis.net/citygml/tunnel/2.0"
                                xmlns:veg="http://www.opengis.net/citygml/vegetation/2.0"
                                xmlns:wtr="http://www.opengis.net/citygml/waterbody/2.0"
                                xmlns:xlink="http://www.w3.org/1999/xlink"
                                xmlns:gml="http://www.opengis.net/gml">
                  %s
                </core:CityModel>
                """.formatted(Arrays.stream(cityObjects)
                .map(cityObject -> nested("core:cityObjectMember", cityObject))
                .collect(Collectors.joining())));

        CityGMLAdapter adapter = new CityGMLAdapter();
        adapter.initialize(getClass().getClassLoader());

        // A single thread keeps the order of the features.
        List<Feature> features = new CopyOnWriteArrayList<>();
        try (FeatureReader reader = adapter.createReader(new RegularInputFile(input),
                new ReadOptions().setTempDirectory(tempDir).setNumberOfThreads(1))) {
            reader.read(features::add);
        }

        WriteOptions options = new WriteOptions()
                .setTempDirectory(tempDir)
                .setFormatOptions(ConfigObject.<OutputFormatOptions>of(new CityGMLFormatOptions().setVersion(version)));

        Path output = tempDir.resolve("output.gml");
        try (RegularOutputFile outputFile = new RegularOutputFile(output);
             FeatureWriter writer = adapter.createWriter(outputFile, options)) {
            for (Feature feature : features) {
                writer.write(feature).get();
            }
        }

        return Files.readString(output);
    }
}
