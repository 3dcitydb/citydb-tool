/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.transform;

import net.sf.saxon.lib.Logger;
import org.slf4j.LoggerFactory;

import javax.xml.transform.ErrorListener;
import javax.xml.transform.TransformerException;
import javax.xml.transform.stream.StreamResult;
import java.io.StringWriter;

class XSLTLogger extends Logger implements ErrorListener {
    private final org.slf4j.Logger logger = LoggerFactory.getLogger(XSLTLogger.class);

    @Override
    public void println(String message, int severity) {
        switch (severity) {
            case Logger.INFO -> logger.info(message);
            case Logger.WARNING -> logger.warn(message);
            default -> logger.debug(message);
        }
    }

    @Override
    public StreamResult asStreamResult() {
        return new StreamResult(new StringWriter() {
            @Override
            public void close() {
                println(toString(), Logger.INFO);
            }
        });
    }

    @Override
    public void warning(TransformerException e) {
        logger.warn(e.getMessageAndLocation());
    }

    @Override
    public void error(TransformerException e) {
        logger.error(e.getMessageAndLocation());
    }

    @Override
    public void fatalError(TransformerException e) {
        logger.error(e.getMessageAndLocation());
    }
}
