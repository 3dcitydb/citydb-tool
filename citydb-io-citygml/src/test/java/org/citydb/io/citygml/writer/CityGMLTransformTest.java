/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.writer;

import org.citydb.core.file.input.RegularInputFile;
import org.citydb.core.file.output.RegularOutputFile;
import org.citydb.io.citygml.reader.CityGMLReaderFactory;
import org.citydb.io.reader.ReadOptions;
import org.citydb.io.writer.WriteException;
import org.citydb.io.writer.WriteOptions;
import org.citygml4j.core.model.CityGMLVersion;
import org.citygml4j.core.model.building.Building;
import org.citygml4j.xml.CityGMLContext;
import org.citygml4j.xml.reader.CityGMLReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class CityGMLTransformTest {
    private static final String IDENTITY = """
            <xsl:template match="@*|node()">
              <xsl:copy><xsl:apply-templates select="@*|node()"/></xsl:copy>
            </xsl:template>
            """;

    @TempDir
    private Path tempDir;

    @Test
    void localStylesheetsAndDocumentsAreLoaded() throws Exception {
        stylesheet("identity.xsl", IDENTITY);
        Files.writeString(tempDir.resolve("names.xml"), "<name>local</name>");

        for (String element : List.of("include", "import")) {
            Path stylesheet = stylesheet("main.xsl", "<xsl:" + element + " href=\"identity.xsl\"/>" + name("names.xml"));
            assertEquals(1, count(write(stylesheet), ">local<"));
            assertEquals("local", readName(stylesheet));
        }
    }

    @Test
    void remoteDocumentsAreNotLoaded() throws Exception {
        Path stylesheet = stylesheet("remote.xsl", IDENTITY + name("http://localhost:1/names.xml"));
        Throwable e = assertThrows(WriteException.class, () -> write(stylesheet));
        while (e.getCause() != null) {
            e = e.getCause();
        }

        assertTrue(e.getMessage().contains("prohibited"), e.getMessage());
    }

    @Test
    void contentAddedToCityModelIsWrittenOnce() throws Exception {
        Path stylesheet = stylesheet("add.xsl", IDENTITY + """
                <xsl:template match="core:CityModel">
                  <xsl:copy>
                    <gml:description>added</gml:description>
                    <xsl:apply-templates select="@*|node()"/>
                  </xsl:copy>
                </xsl:template>
                """);

        assertEquals(1, count(write(stylesheet), ">added<"));
    }

    @Test
    void messagesAreNotWrittenToStandardError() throws Exception {
        Path stylesheet = stylesheet("message.xsl", IDENTITY + """
                <xsl:template match="bldg:Building"><xsl:message>hello</xsl:message><xsl:copy/></xsl:template>
                """);

        PrintStream original = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true));
        try {
            write(stylesheet);
        } finally {
            System.setErr(original);
        }

        assertFalse(captured.toString().contains("hello"), captured.toString());
    }

    @Test
    void outputIsClosedIfTransformationFails() throws Exception {
        Path stylesheet = stylesheet("fail.xsl", """
                <xsl:template match="core:CityModel"><xsl:message terminate="yes">stop</xsl:message></xsl:template>
                """);

        AtomicBoolean closed = new AtomicBoolean();
        CityGMLChunkWriter writer = createWriter(stylesheet, closed);
        assertThrows(WriteException.class, writer::close);
        assertTrue(closed.get());
    }

    private String write(Path stylesheet) throws Exception {
        CityGMLChunkWriter writer = createWriter(stylesheet, new AtomicBoolean());
        try {
            Building building = new Building();
            building.setId("B");
            writer.bufferMember(building).send(writer.getContentHandler(), false);
        } finally {
            writer.close();
        }

        return Files.readString(tempDir.resolve("output.gml"));
    }

    private CityGMLChunkWriter createWriter(Path stylesheet, AtomicBoolean closed) throws Exception {
        CityGMLFormatOptions formatOptions = new CityGMLFormatOptions()
                .setVersion(CityGMLVersion.v2_0)
                .addXslTransform(stylesheet);

        RegularOutputFile file = new RegularOutputFile(tempDir.resolve("output.gml")) {
            @Override
            public OutputStream openStream() throws IOException {
                return new FilterOutputStream(super.openStream()) {
                    @Override
                    public void close() throws IOException {
                        closed.set(true);
                        super.close();
                    }
                };
            }
        };

        return CityGMLWriterFactory.newInstance(CityGMLContext.newInstance(), new WriteOptions(), formatOptions)
                .createWriter(file);
    }

    private String readName(Path stylesheet) throws Exception {
        Path file = Files.writeString(tempDir.resolve("input.gml"), """
                <CityModel xmlns="http://www.opengis.net/citygml/2.0"
                           xmlns:bldg="http://www.opengis.net/citygml/building/2.0">
                  <cityObjectMember><bldg:Building/></cityObjectMember>
                </CityModel>
                """);

        CityGMLReaderFactory factory = CityGMLReaderFactory.newInstance(CityGMLContext.newInstance(), new ReadOptions(),
                new org.citydb.io.citygml.reader.CityGMLFormatOptions().addXslTransform(stylesheet));
        try (CityGMLReader reader = factory.createReader(new RegularInputFile(file), factory.createInputFactory())) {
            return reader.next().getNames().getFirst().getValue();
        }
    }

    private String name(String document) {
        return """
                <xsl:template match="bldg:Building">
                  <xsl:copy><gml:name><xsl:value-of select="document('%s')"/></gml:name></xsl:copy>
                </xsl:template>
                """.formatted(document);
    }

    private Path stylesheet(String name, String content) throws Exception {
        return Files.writeString(tempDir.resolve(name), """
                <xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:core="http://www.opengis.net/citygml/2.0"
                                xmlns:bldg="http://www.opengis.net/citygml/building/2.0"
                                xmlns:gml="http://www.opengis.net/gml">%s</xsl:stylesheet>
                """.formatted(content));
    }

    private int count(String xml, String text) {
        return xml.split(text, -1).length - 1;
    }
}
