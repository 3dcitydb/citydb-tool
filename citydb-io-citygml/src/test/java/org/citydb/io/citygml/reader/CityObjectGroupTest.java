/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader;

import org.citydb.core.file.input.RegularInputFile;
import org.citydb.io.IOAdapter;
import org.citydb.io.citygml.CityGMLAdapter;
import org.citydb.io.citygml.CityJSONAdapter;
import org.citydb.io.citygml.reader.options.FormatOptions;
import org.citydb.io.citygml.reader.options.LodOptions;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadOptions;
import org.citydb.model.appearance.X3DMaterial;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.feature.Feature;
import org.citydb.model.feature.FeatureType;
import org.citydb.model.geometry.Polygon;
import org.citydb.model.walker.ModelWalker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CityObjectGroupTest {
    private static final int NUMBER_OF_BUILDINGS = 2000;
    private static final String MEMBER = "<grp:groupMember xlink:href=\"#B\"/>";

    @TempDir
    Path tempDir;

    // E is empty, N only contains E and NN only contains N. L only contains a building without LoD 2.
    private final List<String> cityGML = List.of(
            building("B1", 1), building("B2", 2),
            group("G", "B1", "B2"), group("L", "B1"), group("NN", "N"), group("N", "E"), group("E"), group("P", "G"));
    private final List<String> cityJSON = List.of(
            jsonGroup("G", "B1", "B2"), jsonGroup("L", "B1"), jsonGroup("NN", "N"), jsonGroup("N", "E"),
            jsonGroup("E"), jsonGroup("P", "G"), jsonBuilding("B1", 1), jsonBuilding("B2", 2));

    @Test
    void groupsWithoutMembersAreSkipped() throws Exception {
        Map<String, Integer> expected = Map.of("G", 2, "L", 1, "P", 1);
        assertEquals(expected, readCityGML(cityGML, null));
        assertEquals(expected, readCityJSON(cityJSON, null));
    }

    @Test
    void removedFeaturesAreRemovedFromGroups() throws Exception {
        Map<String, Integer> expected = Map.of("G", 1, "P", 1);
        assertEquals(expected, readCityGML(cityGML, new LodOptions().withLod(2)));
        assertEquals(expected, readCityJSON(cityJSON, new LodOptions().withLod(2)));
    }

    @Test
    void groupLosingItsGeometryIsKept() throws Exception {
        String group = """
                "G": {"type": "CityObjectGroup", "children": ["B2"], "geometry": [
                  {"type": "MultiSurface", "lod": "1", "boundaries": [[[0, 1, 2, 3]]]}]}""";
        assertEquals(Map.of("G", 1), readCityJSON(List.of(group, jsonBuilding("B2", 2)), new LodOptions().withLod(2)));
    }

    @Test
    void referencesInGroupGeometriesAreResolved() throws Exception {
        String geometry = multiSurface(polygon("P"), """
                <gml:OrientableSurface orientation="-"><gml:baseSurface xlink:href="#P"/></gml:OrientableSurface>""");
        Feature group = readGroup(List.of(groupWith("G", MEMBER + "<grp:geometry>" + geometry + "</grp:geometry>")), "");
        assertEquals(2, countPolygons(group));
    }

    @Test
    void groupGeometriesCanReferenceOtherFeatures() throws Exception {
        String building = "<bldg:Building gml:id=\"B\"><bldg:lod1MultiSurface>" + multiSurface(polygon("P"))
                + "</bldg:lod1MultiSurface></bldg:Building>";
        String group = groupWith("G", MEMBER + """
                <grp:geometry><gml:MultiSurface><gml:surfaceMember xlink:href="#P"/></gml:MultiSurface></grp:geometry>""");

        // the group must be related to the building regardless of their order
        for (List<String> cityObjects : List.of(List.of(building, group), List.of(group, building))) {
            Feature feature = readGroup(cityObjects, "");
            assertEquals(1, countPolygons(feature));
            assertEquals(1, feature.getAttributes().get(Name.of("relatedTo", Namespaces.CORE)).size());
        }
    }

    @Test
    void globalAppearancesAreAssignedToGroupGeometries() throws Exception {
        Feature group = readGroup(List.of(
                groupWith("G", MEMBER + "<grp:geometry>" + multiSurface(polygon("P")) + "</grp:geometry>")), """
                <app:appearanceMember>
                  <app:Appearance>
                    <app:surfaceDataMember>
                      <app:X3DMaterial>
                        <app:diffuseColor>1 0 0</app:diffuseColor>
                        <app:target>#P</app:target>
                      </app:X3DMaterial>
                    </app:surfaceDataMember>
                  </app:Appearance>
                </app:appearanceMember>""");

        List<String> targets = new ArrayList<>();
        group.accept(new ModelWalker() {
            @Override
            public void visit(X3DMaterial material) {
                material.getTargets().forEach(target -> targets.add(target.getObjectId().orElseThrow()));
            }
        });

        assertEquals(List.of("P"), targets);
    }

    // Every tenth building has LoD 2. The other buildings are removed from the group by several threads.
    @Test
    void membersAreRemovedWithSeveralThreads() throws Exception {
        List<String> cityGML = new ArrayList<>();
        List<String> cityJSON = new ArrayList<>();
        String[] members = new String[NUMBER_OF_BUILDINGS];
        for (int i = 0; i < NUMBER_OF_BUILDINGS; i++) {
            members[i] = "B" + i;
            cityGML.add(building(members[i], i % 10 == 0 ? 2 : 1));
            cityJSON.add(jsonBuilding(members[i], i % 10 == 0 ? 2 : 1));
        }

        cityGML.add(group("G", members));
        cityJSON.add(jsonGroup("G", members));

        Map<String, Integer> expected = Map.of("G", NUMBER_OF_BUILDINGS / 10);
        assertEquals(expected, readCityGML(cityGML, new LodOptions().withLod(2)));
        assertEquals(expected, readCityJSON(cityJSON, new LodOptions().withLod(2)));
    }

    private String building(String id, int lod) {
        return """
                <bldg:Building gml:id="%1$s">
                  <bldg:lod%2$dMultiSurface>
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
                  </bldg:lod%2$dMultiSurface>
                </bldg:Building>""".formatted(id, lod);
    }

    private String group(String id, String... members) {
        StringBuilder group = new StringBuilder("<grp:CityObjectGroup gml:id=\"" + id + "\">");
        for (String member : members) {
            group.append("<grp:groupMember xlink:href=\"#").append(member).append("\"/>");
        }

        return group.append("</grp:CityObjectGroup>").toString();
    }

    private String groupWith(String id, String content) {
        return "<grp:CityObjectGroup gml:id=\"" + id + "\">" + content + "</grp:CityObjectGroup>";
    }

    private String multiSurface(String... surfaces) {
        return "<gml:MultiSurface><gml:surfaceMember>"
                + String.join("</gml:surfaceMember><gml:surfaceMember>", surfaces)
                + "</gml:surfaceMember></gml:MultiSurface>";
    }

    private String polygon(String id) {
        return """
                <gml:Polygon gml:id="%s">
                  <gml:exterior>
                    <gml:LinearRing>
                      <gml:posList srsDimension="3">0 0 0 1 0 0 1 1 0 0 1 0 0 0 0</gml:posList>
                    </gml:LinearRing>
                  </gml:exterior>
                </gml:Polygon>""".formatted(id);
    }

    private int countPolygons(Feature feature) {
        List<Polygon> polygons = new ArrayList<>();
        feature.accept(new ModelWalker() {
            @Override
            public void visit(Polygon polygon) {
                polygons.add(polygon);
            }
        });

        return polygons.size();
    }

    private String jsonBuilding(String id, int lod) {
        return """
                "%s": {"type": "Building", "geometry": [
                  {"type": "MultiSurface", "lod": "%d", "boundaries": [[[0, 1, 2, 3]]]}]}""".formatted(id, lod);
    }

    private String jsonGroup(String id, String... members) {
        String children = members.length > 0 ? "\"" + String.join("\", \"", members) + "\"" : "";
        return "\"%s\": {\"type\": \"CityObjectGroup\", \"children\": [%s]}".formatted(id, children);
    }

    private Map<String, Integer> readCityGML(List<String> cityObjects, LodOptions lodOptions) throws Exception {
        return countMembers(readCityGML(cityObjects, "", new CityGMLFormatOptions().setLodOptions(lodOptions)));
    }

    private Feature readGroup(List<String> cityObjects, String appearances) throws Exception {
        Map<String, Feature> groups = readCityGML(cityObjects, appearances,
                new CityGMLFormatOptions().setCreateCityObjectRelations(true));
        assertEquals(Set.of("G"), groups.keySet());
        return groups.get("G");
    }

    private Map<String, Feature> readCityGML(List<String> cityObjects, String appearances, CityGMLFormatOptions formatOptions) throws Exception {
        return read(new CityGMLAdapter(), "test.gml", """
                <core:CityModel xmlns:core="http://www.opengis.net/citygml/2.0"
                                xmlns:bldg="http://www.opengis.net/citygml/building/2.0"
                                xmlns:grp="http://www.opengis.net/citygml/cityobjectgroup/2.0"
                                xmlns:app="http://www.opengis.net/citygml/appearance/2.0"
                                xmlns:xlink="http://www.w3.org/1999/xlink"
                                xmlns:gml="http://www.opengis.net/gml">
                  <core:cityObjectMember>%s</core:cityObjectMember>
                  %s
                </core:CityModel>
                """.formatted(String.join("</core:cityObjectMember><core:cityObjectMember>", cityObjects), appearances),
                formatOptions);
    }

    private Map<String, Integer> readCityJSON(List<String> cityObjects, LodOptions lodOptions) throws Exception {
        return countMembers(read(new CityJSONAdapter(), "test.city.json", """
                {
                  "type": "CityJSON",
                  "version": "2.0",
                  "transform": {"scale": [1.0, 1.0, 1.0], "translate": [0.0, 0.0, 0.0]},
                  "CityObjects": {%s},
                  "vertices": [[0, 0, 0], [1, 0, 0], [1, 1, 0], [0, 1, 0]]
                }
                """.formatted(String.join(",", cityObjects)),
                new CityJSONFormatOptions().setLodOptions(lodOptions)));
    }

    private Map<String, Feature> read(IOAdapter adapter, String fileName, String content, FormatOptions<?> formatOptions) throws Exception {
        Path file = tempDir.resolve(fileName);
        Files.writeString(file, content);
        adapter.initialize(adapter.getClass().getClassLoader());

        ReadOptions options = new ReadOptions()
                .setNumberOfThreads(8)
                .setTempDirectory(tempDir);
        options.getFormatOptions().set(formatOptions);

        Map<String, Feature> prepass = new ConcurrentHashMap<>();
        Map<String, Feature> groups = new ConcurrentHashMap<>();
        try (FeatureReader reader = adapter.createReader(new RegularInputFile(file), options)) {
            reader.prepass(feature -> addGroup(feature, prepass));
            reader.read(feature -> addGroup(feature, groups));
        }

        assertEquals(countMembers(prepass), countMembers(groups));
        groups.forEach((id, group) -> assertEquals(countPolygons(prepass.get(id)), countPolygons(group)));
        return groups;
    }

    private void addGroup(Feature feature, Map<String, Feature> groups) {
        if (feature.getFeatureType().equals(FeatureType.CITY_OBJECT_GROUP.getName())) {
            groups.put(feature.getObjectId().orElseThrow(), feature);
        }
    }

    private Map<String, Integer> countMembers(Map<String, Feature> groups) {
        return groups.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry ->
                entry.getValue().getAttributes().get(Name.of("groupMember", Namespaces.CITY_OBJECT_GROUP)).size()));
    }
}
