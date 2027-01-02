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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoomHeightTest {
    private static final String ROOM_HEIGHT = """
            <bldg:RoomHeight>
              <bldg:highReference>ceiling</bldg:highReference>
              <bldg:lowReference>floor</bldg:lowReference>
              <bldg:status>measured</bldg:status>
              <bldg:value uom="m">2.6</bldg:value>
            </bldg:RoomHeight>""";

    @TempDir
    private Path tempDir;

    @Test
    void roomHeightsAreWritten() throws Exception {
        CityGMLAdapter adapter = new CityGMLAdapter();
        adapter.initialize(getClass().getClassLoader());

        List<Feature> features = read(adapter, """
                <core:CityModel xmlns:core="http://www.opengis.net/citygml/3.0"
                                xmlns:bldg="http://www.opengis.net/citygml/building/3.0"
                                xmlns:gml="http://www.opengis.net/gml/3.2">
                  <core:cityObjectMember>
                    <bldg:Building gml:id="B">
                      <bldg:buildingRoom>
                        <bldg:BuildingRoom gml:id="R">
                          <bldg:roomHeight>%s</bldg:roomHeight>
                        </bldg:BuildingRoom>
                      </bldg:buildingRoom>
                    </bldg:Building>
                  </core:cityObjectMember>
                </core:CityModel>""".formatted(ROOM_HEIGHT));
        assertEquals(1, features.size());

        String output = write(adapter, features);
        assertTrue(output.replaceAll(">\\s+<", "><").contains(ROOM_HEIGHT.replaceAll(">\\s+<", "><")), output);
    }

    private List<Feature> read(CityGMLAdapter adapter, String content) throws Exception {
        Path file = tempDir.resolve("input.gml");
        Files.writeString(file, content);

        List<Feature> features = Collections.synchronizedList(new ArrayList<>());
        try (FeatureReader reader = adapter.createReader(new RegularInputFile(file),
                new ReadOptions().setTempDirectory(tempDir))) {
            reader.read(features::add);
        }

        return features;
    }

    private String write(CityGMLAdapter adapter, List<Feature> features) throws Exception {
        WriteOptions options = new WriteOptions().setFormatOptions(ConfigObject.<OutputFormatOptions>of(
                new CityGMLFormatOptions().setVersion(CityGMLVersion.v3_0)));

        Path file = tempDir.resolve("output.gml");
        try (RegularOutputFile outputFile = new RegularOutputFile(file);
             FeatureWriter writer = adapter.createWriter(outputFile, options)) {
            for (Feature feature : features) {
                writer.write(feature).get();
            }
        }

        return Files.readString(file);
    }
}
