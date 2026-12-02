package sqlancer.spark.ast;

import java.util.List;

// name() OVER (PARTITION BY ... ORDER BY ...): a ranking function of a window.
public class SparkWindowFunction implements SparkExpression {

    private final String name;
    private final List<SparkExpression> partitionBy;
    private final List<SparkExpression> orderBy;

    public SparkWindowFunction(String name, List<SparkExpression> partitionBy, List<SparkExpression> orderBy) {
        this.name = name;
        this.partitionBy = partitionBy;
        this.orderBy = orderBy;
    }

    public String getName() {
        return name;
    }

    public List<SparkExpression> getPartitionBy() {
        return partitionBy;
    }

    public List<SparkExpression> getOrderBy() {
        return orderBy;
    }
}
