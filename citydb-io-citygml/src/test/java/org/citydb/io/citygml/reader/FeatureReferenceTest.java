/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader;

import org.citydb.core.cache.PersistentMapStore;
import org.citydb.core.file.input.RegularInputFile;
import org.citydb.io.citygml.CityGMLAdapter;
import org.citydb.io.citygml.reader.preprocess.CityGMLPreprocessor;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadOptions;
import org.citydb.model.feature.Feature;
import org.citydb.model.walker.ModelWalker;
import org.citygml4j.core.model.building.Building;
import org.citygml4j.xml.CityGMLContext;
import org.citygml4j.xml.reader.CityGMLReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class FeatureReferenceTest {
    @TempDir
    Path tempDir;

    private Path file;

    @BeforeEach
    void setUp() {
        file = tempDir.resolve("test.gml");
    }

    // The storey S is referenced by U1 before it occurs in the file.
    @Test
    void featuresSharingGeometriesOfOtherFeaturesKeepTheirIds() throws Exception {
        write(building("B", subdivision("BuildingUnit", "U1", reference("storey", "S"))
                + subdivision("BuildingUnit", "U2", multiSurface(2, surfaceReference("P")))
                + subdivision("Storey", "S", multiSurface(2, surfaceReference("P")))),
                building("X", multiSurface(2, polygon("P"))));

        assertEquals(List.of("U1", "U2", "S"), preprocess().getBuildingSubdivisions().stream()
                .map(property -> property.getObject().getId())
                .toList());
    }

    // The room R is contained in the building and referenced by the storey S.
    @Test
    void crossLodReferencesOfReferencedFeaturesAreReplacedByInlineCopies() throws Exception {
        write(building("B", multiSurface(2, polygon("P"))
                + "<bldg:buildingRoom><bldg:BuildingRoom gml:id=\"R\">" + multiSurface(3, surfaceReference("P"))
                + "</bldg:BuildingRoom></bldg:buildingRoom>"
                + subdivision("Storey", "S", reference("buildingRoom", "R"))));

        assertTrue(preprocess().getBuildingRooms().getFirst().getObject().getLod3MultiSurface().getObject()
                .getSurfaceMember().getFirst().isSetInlineObject());
    }

    // The unit U and the storey S reference each other. Only S also references the furniture F.
    @Test
    void envelopesContainImplicitGeometriesOfReferencedFeatures() throws Exception {
        write(building("B", furniture("F", 10, template("T"))
                + subdivision("BuildingUnit", "U", reference("storey", "S"))
                + subdivision("Storey", "S", reference("buildingFurniture", "F") + reference("buildingUnit", "U"))));

        assertEquals(Map.of("B", "10 10 10, 11 11 10",
                "F", "10 10 10, 11 11 10",
                "S", "10 10 10, 11 11 10"), readEnvelopes());
    }

    @Test
    void envelopesContainSharedImplicitGeometries() throws Exception {
        write(building("B1", furniture("F1", 10, template("T"))),
                building("B2", furniture("F2", 20, "<core:relativeGeometry xlink:href=\"#T\"/>")));

        assertEquals(Map.of("B1", "10 10 10, 11 11 10",
                "F1", "10 10 10, 11 11 10",
                "B2", "20 20 20, 21 21 20",
                "F2", "20 20 20, 21 21 20"), readEnvelopes());
    }

    private String building(String id, String content) {
        return "<bldg:Building gml:id=\"" + id + "\">" + content + "</bldg:Building>";
    }

    private String subdivision(String type, String id, String content) {
        return """
                <bldg:buildingSubdivision>
                  <bldg:%1$s gml:id="%2$s">%3$s</bldg:%1$s>
                </bldg:buildingSubdivision>""".formatted(type, id, content);
    }

    private String reference(String property, String id) {
        return "<bldg:" + property + " xlink:href=\"#" + id + "\"/>";
    }

    private String furniture(String id, int position, String relativeGeometry) {
        return """
                <bldg:buildingFurniture>
                  <bldg:BuildingFurniture gml:id="%1$s">
                    <core:lod3ImplicitRepresentation>
                      <core:ImplicitGeometry>
                        <core:transformationMatrix>1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1</core:transformationMatrix>
                        %3$s
                        <core:referencePoint>
                          <gml:Point>
                            <gml:pos srsDimension="3">%2$d %2$d %2$d</gml:pos>
                          </gml:Point>
                        </core:referencePoint>
                      </core:ImplicitGeometry>
                    </core:lod3ImplicitRepresentation>
                  </bldg:BuildingFurniture>
                </bldg:buildingFurniture>""".formatted(id, position, relativeGeometry);
    }

    private String template(String id) {
        return "<core:relativeGeometry><gml:MultiSurface gml:id=\"" + id + "\">" + polygon(id + "_P")
                + "</gml:MultiSurface></core:relativeGeometry>";
    }

    private String multiSurface(int lod, String members) {
        return """
                <core:lod%1$dMultiSurface>
                  <gml:MultiSurface>%2$s</gml:MultiSurface>
                </core:lod%1$dMultiSurface>""".formatted(lod, members);
    }

    private String surfaceReference(String id) {
        return "<gml:surfaceMember xlink:href=\"#" + id + "\"/>";
    }

    private String polygon(String id) {
        return """
                <gml:surfaceMember>
                  <gml:Polygon gml:id="%s">
                    <gml:exterior>
                      <gml:LinearRing>
                        <gml:posList srsDimension="3">0 0 0 1 0 0 1 1 0 0 1 0 0 0 0</gml:posList>
                      </gml:LinearRing>
                    </gml:exterior>
                  </gml:Polygon>
                </gml:surfaceMember>""".formatted(id);
    }

    private void write(String... buildings) throws Exception {
        Files.writeString(file, """
                <core:CityModel xmlns:core="http://www.opengis.net/citygml/3.0"
                                xmlns:bldg="http://www.opengis.net/citygml/building/3.0"
                                xmlns:xlink="http://www.w3.org/1999/xlink"
                                xmlns:gml="http://www.opengis.net/gml/3.2">
                  <core:cityObjectMember>%s</core:cityObjectMember>
                </core:CityModel>
                """.formatted(String.join("</core:cityObjectMember><core:cityObjectMember>", buildings)));
    }

    // The features are only processed in the order of the file with a single thread.
    private ReadOptions options() {
        return new ReadOptions()
                .setTempDirectory(tempDir)
                .setNumberOfThreads(1);
    }

    private Building preprocess() throws Exception {
        CityGMLReaderFactory factory = CityGMLReaderFactory.newInstance(CityGMLContext.newInstance(),
                options(), new CityGMLFormatOptions());
        try (PersistentMapStore store = PersistentMapStore.builder().tempDirectory(tempDir).build();
             CityGMLReader reader = factory.createReader(new RegularInputFile(file), factory.createInputFactory())) {
            CityGMLPreprocessor preprocessor = new CityGMLPreprocessor(store)
                    .createCityObjectRelations(true)
                    .resolveCrossLodReferences(true)
                    .setNumberOfThreads(1);
            preprocessor.processGlobalObjects(new RegularInputFile(file), factory);
            Building building = (Building) reader.next();
            preprocessor.process(building, 0);
            return building;
        }
    }

    private Map<String, String> readEnvelopes() throws Exception {
        CityGMLAdapter adapter = new CityGMLAdapter();
        adapter.initialize(CityGMLAdapter.class.getClassLoader());

        Map<String, String> envelopes = new TreeMap<>();
        try (FeatureReader reader = adapter.createReader(new RegularInputFile(file), options())) {
            reader.read(feature -> feature.accept(new ModelWalker() {
                @Override
                public void visit(Feature feature) {
                    feature.getEnvelope().ifPresent(envelope -> envelopes.put(feature.getObjectId().orElseThrow(),
                            "%.0f %.0f %.0f, %.0f %.0f %.0f".formatted(
                                    envelope.getLowerCorner().getX(),
                                    envelope.getLowerCorner().getY(),
                                    envelope.getLowerCorner().getZ(),
                                    envelope.getUpperCorner().getX(),
                                    envelope.getUpperCorner().getY(),
                                    envelope.getUpperCorner().getZ())));
                    super.visit(feature);
                }
            }));
        }

        return envelopes;
    }
}
