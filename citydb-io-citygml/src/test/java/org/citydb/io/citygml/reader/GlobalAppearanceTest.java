/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader;

import org.citydb.core.file.input.RegularInputFile;
import org.citydb.io.citygml.CityGMLAdapter;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadOptions;
import org.citydb.model.appearance.ParameterizedTexture;
import org.citydb.model.feature.Feature;
import org.citydb.model.walker.ModelWalker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class GlobalAppearanceTest {
    // The texture has two targets for the same polygon, one for each of its rings.
    private static final String CITYGML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <core:CityModel xmlns:core="http://www.opengis.net/citygml/2.0"
                            xmlns:bldg="http://www.opengis.net/citygml/building/2.0"
                            xmlns:app="http://www.opengis.net/citygml/appearance/2.0"
                            xmlns:gml="http://www.opengis.net/gml">
              <core:cityObjectMember>
                <bldg:Building gml:id="B">
                  <bldg:lod2MultiSurface>
                    <gml:MultiSurface srsDimension="3">
                      <gml:surfaceMember>
                        <gml:Polygon gml:id="polygon">
                          <gml:exterior>
                            <gml:LinearRing gml:id="exterior">
                              <gml:posList>0 0 0 9 0 0 9 9 0 0 9 0 0 0 0</gml:posList>
                            </gml:LinearRing>
                          </gml:exterior>
                          <gml:interior>
                            <gml:LinearRing gml:id="interior">
                              <gml:posList>1 1 0 2 2 0 2 1 0 1 1 0</gml:posList>
                            </gml:LinearRing>
                          </gml:interior>
                        </gml:Polygon>
                      </gml:surfaceMember>
                    </gml:MultiSurface>
                  </bldg:lod2MultiSurface>
                </bldg:Building>
              </core:cityObjectMember>
              <app:appearanceMember>
                <app:Appearance>
                  <app:surfaceDataMember>
                    <app:ParameterizedTexture>
                      <app:imageURI>texture.png</app:imageURI>
                      <app:target uri="#polygon">
                        <app:TexCoordList>
                          <app:textureCoordinates ring="#exterior">0 0 1 0 1 1 0 1 0 0</app:textureCoordinates>
                        </app:TexCoordList>
                      </app:target>
                      <app:target uri="#polygon">
                        <app:TexCoordList>
                          <app:textureCoordinates ring="#interior">0 0 1 1 1 0 0 0</app:textureCoordinates>
                        </app:TexCoordList>
                      </app:target>
                    </app:ParameterizedTexture>
                  </app:surfaceDataMember>
                </app:Appearance>
              </app:appearanceMember>
            </core:CityModel>
            """;

    @TempDir
    Path tempDir;

    @Test
    void textureWithSeveralTargetsForSamePolygon() throws Exception {
        assertEquals(List.of(2), read(false));
    }

    // The prepass retains the global appearances so that they can be resolved again.
    @Test
    void textureWithSeveralTargetsForSamePolygonAfterPrepass() throws Exception {
        assertEquals(List.of(2, 2), read(true));
    }

    private List<Integer> read(boolean prepass) throws Exception {
        Path file = tempDir.resolve("test.gml");
        Files.writeString(file, CITYGML);
        Files.write(tempDir.resolve("texture.png"), new byte[]{1});

        CityGMLAdapter adapter = new CityGMLAdapter();
        adapter.initialize(CityGMLAdapter.class.getClassLoader());

        List<Integer> texturedRings = Collections.synchronizedList(new ArrayList<>());
        try (FeatureReader reader = adapter.createReader(new RegularInputFile(file),
                new ReadOptions().setTempDirectory(tempDir))) {
            if (prepass) {
                reader.prepass(feature -> countTexturedRings(feature, texturedRings));
            }

            reader.read(feature -> countTexturedRings(feature, texturedRings));
        }

        return texturedRings;
    }

    private void countTexturedRings(Feature feature, List<Integer> texturedRings) {
        feature.accept(new ModelWalker() {
            @Override
            public void visit(ParameterizedTexture texture) {
                texturedRings.add(texture.getTextureCoordinates().size());
                super.visit(texture);
            }
        });
    }
}
