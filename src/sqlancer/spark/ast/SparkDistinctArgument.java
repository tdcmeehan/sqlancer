package sqlancer.spark.ast;

// DISTINCT expr, as the argument of an aggregate: the aggregate of the distinct values of expr.
public class SparkDistinctArgument implements SparkExpression {

    private final SparkExpression expr;

    public SparkDistinctArgument(SparkExpression expr) {
        this.expr = expr;
    }

    public SparkExpression getExpr() {
        return expr;
    }
}
