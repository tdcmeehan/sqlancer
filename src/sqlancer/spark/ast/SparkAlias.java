package sqlancer.spark.ast;

import sqlancer.common.ast.newast.NewAliasNode;

public class SparkAlias extends NewAliasNode<SparkExpression> implements SparkExpression {

    public SparkAlias(SparkExpression expr, String alias) {
        super(expr, alias);
    }
}
