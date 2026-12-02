package sqlancer.spark.ast;

import sqlancer.spark.SparkSchema.SparkTable;

// (query) AS alias, whose columns are those of the table that names the alias.
public class SparkDerivedTable implements SparkExpression {

    private final SparkExpression query;
    private final SparkTable alias;

    public SparkDerivedTable(SparkExpression query, SparkTable alias) {
        this.query = query;
        this.alias = alias;
    }

    public SparkExpression getQuery() {
        return query;
    }

    public SparkTable getAlias() {
        return alias;
    }
}
