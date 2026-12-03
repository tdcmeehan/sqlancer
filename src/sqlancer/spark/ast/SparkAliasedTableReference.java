package sqlancer.spark.ast;

import sqlancer.spark.SparkSchema.SparkTable;

// table AS alias, whose columns are those of the table that names the alias.
public class SparkAliasedTableReference implements SparkExpression {

    private final SparkTable table;
    private final SparkTable alias;

    public SparkAliasedTableReference(SparkTable table, SparkTable alias) {
        this.table = table;
        this.alias = alias;
    }

    public SparkTable getTable() {
        return table;
    }

    public SparkTable getAlias() {
        return alias;
    }
}
