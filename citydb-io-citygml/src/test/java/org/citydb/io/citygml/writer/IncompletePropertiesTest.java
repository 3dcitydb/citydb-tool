/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.writer;

import org.citydb.config.common.ConfigObject;
import org.citydb.core.file.output.RegularOutputFile;
import org.citydb.io.citygml.CityGMLAdapter;
import org.citydb.io.citygml.CityJSONAdapter;
import org.citydb.io.writer.FeatureWriter;
import org.citydb.io.writer.WriteOptions;
import org.citydb.io.writer.options.OutputFormatOptions;
import org.citydb.model.address.Address;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.feature.Feature;
import org.citydb.model.property.AddressProperty;
import org.citydb.model.property.Attribute;
import org.citydb.model.property.DataType;
import org.citygml4j.core.model.CityGMLVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IncompletePropertiesTest {
    @TempDir
    private Path tempDir;

    @Test
    void houseNumberIsWrittenWithoutStreet() throws Exception {
        Feature building = building().addAddress(AddressProperty.of(Name.of("address", Namespaces.BUILDING),
                Address.newInstance().setHouseNumber("12a")));

        String cityGML3 = writeCityGML(building, CityGMLVersion.v3_0);
        assertTrue(cityGML3.matches("(?s).*<xAL:Number[^>]*>12a</xAL:Number>.*"), cityGML3);
        assertFalse(cityGML3.contains("NameElement"), cityGML3);

        String cityGML2 = writeCityGML(building, CityGMLVersion.v2_0);
        assertTrue(cityGML2.contains("<xAL:ThoroughfareNumber>12a</xAL:ThoroughfareNumber>"), cityGML2);
        assertFalse(cityGML2.contains("ThoroughfareName>"), cityGML2);

        String cityJSON = writeCityJSON(building);
        assertTrue(cityJSON.contains("\"12a\""), cityJSON);
    }

    @Test
    void areasAndVolumesWithoutValueAreNotWritten() throws Exception {
        Feature building = building()
                .addAttribute(measure("area", DataType.QUALIFIED_AREA, "m2"))
                .addAttribute(measure("volume", DataType.QUALIFIED_VOLUME, "m3"));

        String cityGML = writeCityGML(building, CityGMLVersion.v3_0);
        assertFalse(cityGML.contains("uom="), cityGML);
        assertTrue(cityGML.contains("<typeOfArea>type</typeOfArea>"), cityGML);
        assertTrue(cityGML.contains("<typeOfVolume>type</typeOfVolume>"), cityGML);

        String cityJSON = writeCityJSON(building);
        assertFalse(cityJSON.contains("\"area\"") || cityJSON.contains("\"volume\""), cityJSON);
    }

    @Test
    void areasAndVolumesWithValueAreWritten() throws Exception {
        Feature building = building()
                .addAttribute(measure("area", DataType.QUALIFIED_AREA, "m2").setDoubleValue(0.0))
                .addAttribute(measure("volume", DataType.QUALIFIED_VOLUME, "m3").setDoubleValue(5.5));

        String cityGML = writeCityGML(building, CityGMLVersion.v3_0);
        assertTrue(cityGML.matches("(?s).*<area uom=\"m2\">0(\\.0)?</area>.*"), cityGML);
        assertTrue(cityGML.contains("<volume uom=\"m3\">5.5</volume>"), cityGML);
    }

    private Feature building() {
        return Feature.of(Name.of("Building", Namespaces.BUILDING)).setObjectId("b");
    }

    private Attribute measure(String name, DataType dataType, String uom) {
        return Attribute.of(Name.of(name, Namespaces.CORE), dataType)
                .setStringValue("type")
                .setUom(uom);
    }

    private String writeCityGML(Feature feature, CityGMLVersion version) throws Exception {
        CityGMLAdapter adapter = new CityGMLAdapter();
        adapter.initialize(getClass().getClassLoader());

        Path file = tempDir.resolve("output.gml");
        try (RegularOutputFile outputFile = new RegularOutputFile(file);
             FeatureWriter writer = adapter.createWriter(outputFile,
                     options(new CityGMLFormatOptions().setVersion(version)))) {
            writer.write(feature).get();
        }

        return Files.readString(file);
    }

    private String writeCityJSON(Feature feature) throws Exception {
        CityJSONAdapter adapter = new CityJSONAdapter();
        adapter.initialize(getClass().getClassLoader());

        Path file = tempDir.resolve("output.json");
        try (RegularOutputFile outputFile = new RegularOutputFile(file);
             FeatureWriter writer = adapter.createWriter(outputFile, options(new CityJSONFormatOptions()))) {
            writer.write(feature).get();
        }

        return Files.readString(file);
    }

    private WriteOptions options(OutputFormatOptions formatOptions) {
        return new WriteOptions().setFormatOptions(ConfigObject.<OutputFormatOptions>of(formatOptions));
    }
}
