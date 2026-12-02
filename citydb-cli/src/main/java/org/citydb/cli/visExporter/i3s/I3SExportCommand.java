/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.cli.visExporter.i3s;

import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.Command;
import org.citydb.cli.visExporter.VisExportController;
import org.citydb.config.ConfigException;
import org.citydb.config.common.ConfigObject;
import org.citydb.io.IOAdapter;
import org.citydb.io.IOAdapterManager;
import org.citydb.io.writer.options.OutputFormatOptions;
import org.citydb.vis.I3SAdapter;
import org.citydb.vis.options.I3SFormatOptions;
import picocli.CommandLine;

import java.nio.file.Path;

@CommandLine.Command(
        name = "i3s",
        description = "Export data in OGC I3S format.")
public class I3SExportCommand extends VisExportController<I3SFormatOptions> {
    @CommandLine.Option(names = "--slpk",
            description = "Package the I3S output as a Scene Layer Package (.slpk) file, " +
                    "compatible with ArcGIS Pro. By default, I3S is exported as a folder structure. " +
                    "Recommended output file extension: .slpk")
    private boolean slpk;

    @Override
    protected IOAdapter getIOAdapter(IOAdapterManager ioManager) {
        return ioManager.getAdapter(I3SAdapter.class);
    }

    @Override
    protected I3SFormatOptions newFormatOptions(ConfigObject<OutputFormatOptions> formatOptions)
            throws ExecutionException {
        try {
            return formatOptions.getOrElse(I3SFormatOptions.class, I3SFormatOptions::new);
        } catch (ConfigException e) {
            throw new ExecutionException("Failed to get I3S format options from config.", e);
        }
    }

    /**
     * A scene layer package is only recognized by ArcGIS under the
     * {@code .slpk} extension, so that is what an extension-less output path
     * gets when packaging is enabled — on the command line or in the config.
     */
    @Override
    protected String getDefaultFileExtension(IOAdapterManager ioManager, IOAdapter ioAdapter,
                                             OutputFormatOptions formatOptions) {
        if (formatOptions instanceof I3SFormatOptions options && options.isSlpk()) {
            return ".slpk";
        }
        return super.getDefaultFileExtension(ioManager, ioAdapter, formatOptions);
    }

    /**
     * With packaging enabled the writer produces the archive itself and no
     * folder.
     */
    @Override
    protected Path getOutputLocation(Path outputFile, OutputFormatOptions formatOptions) {
        if (formatOptions instanceof I3SFormatOptions options && options.isSlpk()) {
            return outputFile;
        }
        return super.getOutputLocation(outputFile, formatOptions);
    }

    @Override
    protected void applyAdditionalFormatOptions(I3SFormatOptions options) {
        if (Command.hasMatchedOption("--slpk", commandSpec)) {
            options.setSlpk(slpk);
        }
    }
}
