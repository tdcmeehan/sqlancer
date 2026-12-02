package sqlancer.spark.ast;

public class SparkScalarSubquery implements SparkExpression {

    private final SparkExpression subquery;

    public SparkScalarSubquery(SparkExpression subquery) {
        this.subquery = subquery;
    }

    public SparkExpression getSubquery() {
        return subquery;
    }
}
