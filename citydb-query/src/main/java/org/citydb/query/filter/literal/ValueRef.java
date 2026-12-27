/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.query.filter.literal;

import org.citydb.query.filter.common.CharacterExpression;
import org.citydb.query.filter.common.FilterVisitor;
import org.citydb.query.filter.common.GeometryExpression;
import org.citydb.query.filter.common.Sign;
import org.citydb.query.filter.operation.NumericExpression;

import java.util.Optional;

public final class ValueRef implements GeometryExpression, NumericExpression, CharacterExpression {
    private final String typeCast;
    private Sign sign;

    private ValueRef(String typeCast) {
        this.typeCast = typeCast;
    }

    public static ValueRef newInstance() {
        return new ValueRef(null);
    }

    public static ValueRef of(String typeCast) {
        return new ValueRef(typeCast);
    }

    public Optional<String> getTypeCast() {
        return Optional.ofNullable(typeCast);
    }

    @Override
    public Sign getSign() {
        return sign != null ? sign : Sign.PLUS;
    }

    @Override
    public NumericExpression negate() {
        sign = sign == null ? Sign.MINUS : null;
        return this;
    }

    @Override
    public void accept(FilterVisitor visitor) {
        visitor.visit(this);
    }
}
