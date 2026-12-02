package sqlancer.spark.ast;

import sqlancer.common.ast.newast.NewPostfixTextNode;

public class SparkPostfixText extends NewPostfixTextNode<SparkExpression> implements SparkExpression {

    public SparkPostfixText(SparkExpression expr, String text) {
        super(expr, text);
    }
}
