/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.transform;

import net.sf.saxon.TransformerFactoryImpl;
import org.citygml4j.xml.transform.TransformerPipeline;

import javax.xml.XMLConstants;
import javax.xml.transform.Source;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.sax.SAXTransformerFactory;
import javax.xml.transform.stream.StreamSource;
import java.nio.file.Path;
import java.util.List;

public class TransformerPipelineFactory {

    public TransformerPipeline createPipeline(List<String> stylesheets) throws TransformerConfigurationException {
        return TransformerPipeline.newInstance(createTransformerFactory(), stylesheets.stream()
                .map(Path::of)
                .map(Path::toFile)
                .map(StreamSource::new)
                .toArray(Source[]::new));
    }

    private SAXTransformerFactory createTransformerFactory() throws TransformerConfigurationException {
        TransformerFactoryImpl factory = new TransformerFactoryImpl();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "file");

        XSLTLogger logger = new XSLTLogger();
        factory.setErrorListener(logger);
        factory.getConfiguration().setLogger(logger);
        return factory;
    }
}
