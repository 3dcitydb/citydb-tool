/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter;

import org.citydb.config.Config;
import org.citydb.config.ConfigManager;
import org.citydb.model.common.PrefixedName;
import org.citydb.operation.exporter.options.PropertyOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExportOptionsTest {
    @TempDir
    Path tempDir;

    @Test
    void propertyOptionsAreReadFromConfig() throws Exception {
        Path file = tempDir.resolve("config.json");
        Files.writeString(file, """
                {
                  "exportOptions": {
                    "propertyOptions": {
                      "core:AbstractFeature": {
                        "exclude": ["gen:internal_*"]
                      },
                      "bldg:Building": {
                        "exclude": ["bldg:buildingRoom", "gen:*"],
                        "keep": ["gen:owner", "gen:bj"],
                        "rename": {"gen:bj": "gen:yearBuilt"}
                      }
                    }
                  }
                }""");

        Config config = ConfigManager.newInstance().read(file, Config.class);
        Map<PrefixedName, PropertyOptions> options = config.getOrElse(ExportOptions.class, ExportOptions::new)
                .getPropertyOptions();

        assertEquals(List.of(PrefixedName.of("core:AbstractFeature"), PrefixedName.of("bldg:Building")),
                List.copyOf(options.keySet()));

        PropertyOptions feature = options.get(PrefixedName.of("core:AbstractFeature"));
        assertEquals(List.of("gen:internal_*"), feature.getExclude().orElseThrow());
        assertTrue(feature.getKeep().isEmpty());
        assertTrue(feature.getRename().isEmpty());

        PropertyOptions building = options.get(PrefixedName.of("bldg:Building"));
        assertEquals(List.of("bldg:buildingRoom", "gen:*"), building.getExclude().orElseThrow());
        assertEquals(List.of("gen:owner", "gen:bj"), building.getKeep().orElseThrow());
        assertEquals(Map.of("gen:bj", "gen:yearBuilt"), building.getRename().orElseThrow());
    }
}
