/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.common;

import picocli.CommandLine;

public class DatabaseIdListOptions extends IdListOptions {
    enum Type {objectId, database}

    @CommandLine.Option(names = "--id-type", paramLabel = "<type>",
            description = "Type of the IDs: ${COMPLETION-CANDIDATES} (default: objectId).")
    private Type type;

    @Override
    public IdList getIdList() {
        IdList idList = super.getIdList();
        if (type != null) {
            idList.setType(switch (type) {
                case objectId -> IdType.OBJECT_ID;
                case database -> IdType.DATABASE;
            });
        }

        return idList;
    }

    @Override
    public void preprocess(CommandLine commandLine) throws Exception {
        super.preprocess(commandLine);

        if (type != null && ids == null && file == null) {
            throw new CommandLine.ParameterException(commandLine,
                    "Error: --id-type can only be used together with --id or --id-file.");
        }

        if (type == Type.database) {
            for (String id : getIdList().getIds()) {
                try {
                    Long.parseLong(id);
                } catch (NumberFormatException e) {
                    throw new CommandLine.ParameterException(commandLine,
                            "Error: A database ID must be an integer but was '" + id + "'.");
                }
            }
        }
    }
}
