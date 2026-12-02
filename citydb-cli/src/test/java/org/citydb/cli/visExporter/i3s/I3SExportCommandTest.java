/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.cli.visExporter.i3s;

import org.citydb.io.IOAdapter;
import org.citydb.io.IOAdapterManager;
import org.citydb.vis.I3SAdapter;
import org.citydb.vis.options.I3SFormatOptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * How the I3S command resolves an output path from the merged format options:
 * the extension appended to a path given without one, and the location
 * reported in the log. Both depend on whether the scene layer is packaged as
 * an SLPK archive or written as a folder.
 */
class I3SExportCommandTest {
    private final I3SExportCommand command = new I3SExportCommand();
    private IOAdapterManager ioManager;
    private IOAdapter ioAdapter;

    @BeforeEach
    void registerAdapter() throws Exception {
        ioManager = IOAdapterManager.newInstance().register(new I3SAdapter());
        ioAdapter = ioManager.getAdapter(I3SAdapter.class);
    }

    @Test
    void folderExportDefaultsToTheAdapterExtension() {
        // The adapter manager hands out registered extensions without the dot.
        assertEquals("i3s", command.getDefaultFileExtension(ioManager, ioAdapter, new I3SFormatOptions()));
    }

    @Test
    void slpkExportDefaultsToSlpkExtension() {
        assertEquals(".slpk", command.getDefaultFileExtension(ioManager, ioAdapter,
                new I3SFormatOptions().setSlpk(true)));
    }

    @Test
    void folderExportIsReportedWithoutExtension() {
        Path outputFile = Path.of("out", "city.i3s");
        assertEquals(Path.of("out", "city"), command.getOutputLocation(outputFile, new I3SFormatOptions()));
    }

    @Test
    void slpkExportIsReportedAsTheArchive() {
        Path outputFile = Path.of("out", "city.slpk");
        assertEquals(outputFile, command.getOutputLocation(outputFile, new I3SFormatOptions().setSlpk(true)));
    }
}
