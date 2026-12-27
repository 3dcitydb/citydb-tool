/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.query.filter.operation;

import org.citydb.query.filter.common.Expression;
import org.citydb.query.filter.common.Sign;
import org.citydb.query.filter.function.Function;
import org.citydb.query.filter.literal.NumericLiteral;
import org.citydb.query.filter.literal.PropertyRef;
import org.citydb.query.filter.literal.ValueRef;

public sealed interface NumericExpression extends Expression
        permits Function, NumericLiteral, PropertyRef, ValueRef, ArithmeticExpression {

    Sign getSign();

    NumericExpression negate();

    private static NumericLiteral literal(Object value) {
        return NumericLiteral.of(value)
                .orElseThrow(() -> new IllegalArgumentException("Invalid numeric operand '" + value + "'."));
    }

    default ArithmeticExpression plus(Object operand) {
        return append(ArithmeticOperator.PLUS, operand);
    }

    default ArithmeticExpression minus(Object operand) {
        return append(ArithmeticOperator.MINUS, operand);
    }

    default ArithmeticExpression multiplyBy(Object operand) {
        return append(ArithmeticOperator.MULTIPLY, operand);
    }

    default ArithmeticExpression divideBy(Object operand) {
        return append(ArithmeticOperator.DIVIDE, operand);
    }

    default ArithmeticExpression power(Object operand) {
        return append(ArithmeticOperator.POWER, operand);
    }

    default ArithmeticExpression modulo(Object operand) {
        return append(ArithmeticOperator.MODULO, operand);
    }

    default ArithmeticExpression intDivideBy(Object operand) {
        return append(ArithmeticOperator.INT_DIVIDE, operand);
    }

    default ArithmeticExpression append(ArithmeticOperator operator, Object operand) {
        NumericExpression rightOperand = operand instanceof NumericExpression expression
                ? expression
                : literal(operand);

        return this instanceof ArithmeticExpression operation
                ? operation.fluentAppend(operator, rightOperand)
                : ArithmeticExpression.of(this, operator, rightOperand);
    }

    default Between between(Object lowerBound, Object upperBound) {
        return Operators.between(this,
                lowerBound instanceof NumericExpression expression ? expression : literal(lowerBound),
                upperBound instanceof NumericExpression expression ? expression : literal(upperBound));
    }

    default Between notBetween(Object lowerBound, Object upperBound) {
        return Operators.notBetween(this,
                lowerBound instanceof NumericExpression expression ? expression : literal(lowerBound),
                upperBound instanceof NumericExpression expression ? expression : literal(upperBound));
    }
}
