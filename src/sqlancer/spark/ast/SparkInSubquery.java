package sqlancer.spark.ast;

public class SparkInSubquery implements SparkExpression {

    private final SparkExpression left;
    private final SparkExpression subquery;
    private final boolean negated;

    public SparkInSubquery(SparkExpression left, SparkExpression subquery, boolean negated) {
        this.left = left;
        this.subquery = subquery;
        this.negated = negated;
    }

    public SparkExpression getLeft() {
        return left;
    }

    public SparkExpression getSubquery() {
        return subquery;
    }

    public boolean isNegated() {
        return negated;
    }
}
