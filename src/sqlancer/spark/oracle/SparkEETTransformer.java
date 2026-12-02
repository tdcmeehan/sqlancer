package sqlancer.spark.oracle;

import java.util.List;
import java.util.stream.Collectors;

import sqlancer.common.oracle.EETTransformer;
import sqlancer.spark.SparkSchema.SparkDataType;
import sqlancer.spark.ast.SparkBetweenOperation;
import sqlancer.spark.ast.SparkBinaryOperation;
import sqlancer.spark.ast.SparkCaseWhen;
import sqlancer.spark.ast.SparkCastOperation;
import sqlancer.spark.ast.SparkConstant;
import sqlancer.spark.ast.SparkExpression;
import sqlancer.spark.ast.SparkFunction;
import sqlancer.spark.ast.SparkInOperation;
import sqlancer.spark.ast.SparkUnaryPostfixOperation;
import sqlancer.spark.ast.SparkUnaryPrefixOperation;
import sqlancer.spark.gen.SparkExpressionGenerator;
import sqlancer.spark.gen.SparkExpressionGenerator.SparkAggregateFunction;
import sqlancer.spark.gen.SparkExpressionGenerator.SparkBinaryLogicalOperator;
import sqlancer.spark.gen.SparkExpressionGenerator.SparkUnaryPostfixOperator;
import sqlancer.spark.gen.SparkExpressionGenerator.SparkUnaryPrefixOperator;

/**
 * EET's equivalent transformations over the expressions of {@link SparkExpressionGenerator}, whose types it knows.
 * Subqueries are leaves: the transformation does not enter them.
 */
public class SparkEETTransformer extends EETTransformer<SparkExpression, SparkDataType> {

    private static final boolean BOOLEAN = true;
    private static final boolean SCALAR = false;

    private final SparkExpressionGenerator gen;

    public SparkEETTransformer(SparkExpressionGenerator gen) {
        this.gen = gen;
    }

    private SparkExpression keepType(SparkExpression original, SparkExpression rebuilt) {
        SparkDataType type = gen.getType(original);
        return type == null ? rebuilt : gen.typed(rebuilt, type);
    }

    private boolean isLogical(SparkBinaryOperation op) {
        return op.getOp() == SparkBinaryLogicalOperator.AND || op.getOp() == SparkBinaryLogicalOperator.OR;
    }

    @Override
    protected SparkExpression descend(SparkExpression expr, boolean booleanContext) {
        if (expr instanceof SparkBinaryOperation) {
            SparkBinaryOperation op = (SparkBinaryOperation) expr;
            boolean context = isLogical(op) ? BOOLEAN : SCALAR;
            return keepType(expr, new SparkBinaryOperation(transformNode(op.getLeft(), context, false),
                    transformNode(op.getRight(), context, false), op.getOp()));
        } else if (expr instanceof SparkUnaryPrefixOperation) {
            SparkUnaryPrefixOperation op = (SparkUnaryPrefixOperation) expr;
            boolean context = op.getOp() == SparkUnaryPrefixOperator.NOT ? BOOLEAN : SCALAR;
            return keepType(expr,
                    new SparkUnaryPrefixOperation(transformNode(op.getExpr(), context, false), op.getOp()));
        } else if (expr instanceof SparkUnaryPostfixOperation) {
            SparkUnaryPostfixOperation op = (SparkUnaryPostfixOperation) expr;
            return keepType(expr,
                    new SparkUnaryPostfixOperation(transformNode(op.getExpr(), SCALAR, false), op.getOp()));
        } else if (expr instanceof SparkCastOperation) {
            SparkCastOperation op = (SparkCastOperation) expr;
            return keepType(expr,
                    new SparkCastOperation(transformNode(op.getExpression(), SCALAR, false), op.getType()));
        } else if (expr instanceof SparkBetweenOperation) {
            SparkBetweenOperation op = (SparkBetweenOperation) expr;
            return keepType(expr,
                    new SparkBetweenOperation(transformNode(op.getLeft(), SCALAR, false),
                            transformNode(op.getMiddle(), SCALAR, false), transformNode(op.getRight(), SCALAR, false),
                            op.isTrue()));
        } else if (expr instanceof SparkInOperation) {
            SparkInOperation op = (SparkInOperation) expr;
            List<SparkExpression> right = op.getRight().stream().map(e -> transformNode(e, SCALAR, false))
                    .collect(Collectors.toList());
            return keepType(expr,
                    new SparkInOperation(transformNode(op.getLeft(), SCALAR, false), right, op.isNegated()));
        } else if (expr instanceof SparkFunction<?>) {
            SparkFunction<?> op = (SparkFunction<?>) expr;
            if (op.getFunc() instanceof SparkAggregateFunction) {
                return expr; // an aggregate's argument is in another scope than the predicate's
            }
            List<SparkExpression> args = op.getArgs().stream().map(e -> transformNode(e, SCALAR, false))
                    .collect(Collectors.toList());
            return keepType(expr, new SparkFunction<>(args, op.getFunc()));
        } else if (expr instanceof SparkCaseWhen) {
            SparkCaseWhen op = (SparkCaseWhen) expr;
            List<SparkExpression> conditions = op.getConditions().stream().map(e -> transformNode(e, BOOLEAN, false))
                    .collect(Collectors.toList());
            List<SparkExpression> results = op.getExpressions().stream().map(e -> transformNode(e, SCALAR, false))
                    .collect(Collectors.toList());
            SparkExpression elseExpr = op.getElseExpr() == null ? null : transformNode(op.getElseExpr(), SCALAR, false);
            return keepType(expr, new SparkCaseWhen(conditions, results, elseExpr));
        }
        return expr;
    }

    @Override
    protected SparkExpression and(SparkExpression left, SparkExpression right) {
        return gen.typed(new SparkBinaryOperation(left, right, SparkBinaryLogicalOperator.AND), SparkDataType.BOOLEAN);
    }

    @Override
    protected SparkExpression orExpr(SparkExpression left, SparkExpression right) {
        return gen.typed(new SparkBinaryOperation(left, right, SparkBinaryLogicalOperator.OR), SparkDataType.BOOLEAN);
    }

    @Override
    protected SparkExpression not(SparkExpression expr) {
        return gen.typed(new SparkUnaryPrefixOperation(expr, SparkUnaryPrefixOperator.NOT), SparkDataType.BOOLEAN);
    }

    @Override
    protected SparkExpression isNull(SparkExpression expr) {
        return gen.typed(new SparkUnaryPostfixOperation(expr, SparkUnaryPostfixOperator.IS_NULL),
                SparkDataType.BOOLEAN);
    }

    @Override
    protected SparkExpression isNotNull(SparkExpression expr) {
        return gen.typed(new SparkUnaryPostfixOperation(expr, SparkUnaryPostfixOperator.IS_NOT_NULL),
                SparkDataType.BOOLEAN);
    }

    @Override
    protected SparkExpression trueConstant() {
        return gen.typed(SparkConstant.createBooleanConstant(true), SparkDataType.BOOLEAN);
    }

    @Override
    protected SparkExpression falseConstant() {
        return gen.typed(SparkConstant.createBooleanConstant(false), SparkDataType.BOOLEAN);
    }

    @Override
    protected SparkExpression caseWhen(SparkExpression condition, SparkExpression thenExpr, SparkExpression elseExpr) {
        SparkExpression result = new SparkCaseWhen(List.of(condition), List.of(thenExpr), elseExpr);
        SparkDataType type = gen.getType(thenExpr);
        return type == null ? result : gen.typed(result, type);
    }

    @Override
    protected SparkExpression generateBooleanExpression() {
        return gen.generateExpression(SparkDataType.BOOLEAN);
    }

    @Override
    protected SparkDataType inferType(SparkExpression expr) {
        return gen.getType(expr);
    }

    @Override
    protected SparkExpression generateExpressionOfType(SparkDataType type) {
        return gen.generateExpression(type);
    }

    @Override
    protected boolean isCaseWhenApplicable(SparkExpression expr) {
        // A CASE around an aggregate would put the aggregate in a scalar context, and an untyped node
        // (a column of SELECT *) has no CASE.
        if (expr instanceof SparkFunction<?> && ((SparkFunction<?>) expr).getFunc() instanceof SparkAggregateFunction) {
            return false;
        }
        return gen.getType(expr) != null;
    }
}
