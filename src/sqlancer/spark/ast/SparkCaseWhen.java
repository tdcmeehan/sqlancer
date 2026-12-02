package sqlancer.spark.ast;

import java.util.List;

// CASE WHEN c1 THEN e1 ... ELSE e END, without an operand.
public class SparkCaseWhen implements SparkExpression {

    private final List<SparkExpression> conditions;
    private final List<SparkExpression> expressions;
    private final SparkExpression elseExpr;

    public SparkCaseWhen(List<SparkExpression> conditions, List<SparkExpression> expressions,
            SparkExpression elseExpr) {
        if (conditions.size() != expressions.size() || conditions.isEmpty()) {
            throw new IllegalArgumentException();
        }
        this.conditions = conditions;
        this.expressions = expressions;
        this.elseExpr = elseExpr;
    }

    public List<SparkExpression> getConditions() {
        return conditions;
    }

    public List<SparkExpression> getExpressions() {
        return expressions;
    }

    public SparkExpression getElseExpr() {
        return elseExpr;
    }
}
