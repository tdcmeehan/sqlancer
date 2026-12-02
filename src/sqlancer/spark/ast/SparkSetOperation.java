package sqlancer.spark.ast;

import sqlancer.Randomly;

public class SparkSetOperation implements SparkExpression {

    public enum SetOperator {
        UNION("UNION"), UNION_ALL("UNION ALL"), INTERSECT("INTERSECT"), INTERSECT_ALL("INTERSECT ALL"),
        EXCEPT("EXCEPT"), EXCEPT_ALL("EXCEPT ALL");

        private final String textRepr;

        SetOperator(String textRepr) {
            this.textRepr = textRepr;
        }

        public String getTextRepresentation() {
            return textRepr;
        }

        public static SetOperator getRandom() {
            return Randomly.fromOptions(values());
        }
    }

    private final SparkExpression left;
    private final SparkExpression right;
    private final SetOperator operator;

    public SparkSetOperation(SparkExpression left, SparkExpression right, SetOperator operator) {
        this.left = left;
        this.right = right;
        this.operator = operator;
    }

    public SparkExpression getLeft() {
        return left;
    }

    public SparkExpression getRight() {
        return right;
    }

    public SetOperator getOperator() {
        return operator;
    }
}
