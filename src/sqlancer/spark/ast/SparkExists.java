package sqlancer.spark.ast;

public class SparkExists implements SparkExpression {

    private final SparkExpression subquery;
    private final boolean negated;

    public SparkExists(SparkExpression subquery, boolean negated) {
        this.subquery = subquery;
        this.negated = negated;
    }

    public SparkExpression getSubquery() {
        return subquery;
    }

    public boolean isNegated() {
        return negated;
    }
}
