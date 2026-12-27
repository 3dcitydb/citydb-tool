/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.query.filter.encoding;

import org.citydb.query.filter.Filter;
import org.citydb.query.filter.common.Expression;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DWithinTest {

    @Test
    void distancesSurviveWritingAndReading() throws FilterParseException {
        for (String filter : List.of(
                "S_DWITHIN(core:envelope, POINT(1 2), 0)",
                "S_DWITHIN(core:envelope, POINT(1 2), 0, 'm')",
                "S_BEYOND(core:envelope, POINT(1 2), 0)",
                "S_BEYOND(core:envelope, POINT(1 2), 10.5, 'm')")) {
            Expression expression = Filter.ofText(filter).getExpression();

            String text = FilterTextWriter.newInstance().write(expression);
            assertEquals(text, FilterTextWriter.newInstance().write(Filter.ofText(text).getExpression()));

            String json = FilterJSONWriter.newInstance().write(expression);
            assertEquals(json, FilterJSONWriter.newInstance().write(Filter.ofJSON(json).getExpression()));
            assertEquals(text, FilterTextWriter.newInstance().write(Filter.ofJSON(json).getExpression()));
        }
    }
}
