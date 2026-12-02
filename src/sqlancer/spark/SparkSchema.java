package sqlancer.spark;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import sqlancer.Randomly;
import sqlancer.SQLConnection;
import sqlancer.common.schema.AbstractRelationalTable;
import sqlancer.common.schema.AbstractSchema;
import sqlancer.common.schema.AbstractTableColumn;
import sqlancer.common.schema.AbstractTables;
import sqlancer.common.schema.TableIndex;
import sqlancer.spark.SparkSchema.SparkTable;

public class SparkSchema extends AbstractSchema<SparkGlobalState, SparkTable> {

    public enum SparkDataType {
        STRING("STRING"), INTEGER("INT"), BIGINT("BIGINT"), DOUBLE("DOUBLE"), DECIMAL("DECIMAL(10,2)"),
        BOOLEAN("BOOLEAN"), TIMESTAMP("TIMESTAMP"), DATE("DATE");

        private final String sqlName;

        SparkDataType(String sqlName) {
            this.sqlName = sqlName;
        }

        public String getSqlName() {
            return sqlName;
        }

        public boolean isNumeric() {
            return this == INTEGER || this == BIGINT || this == DOUBLE || this == DECIMAL;
        }

        public boolean isExact() {
            return this == INTEGER || this == BIGINT || this == DECIMAL;
        }

        public static SparkDataType getRandomType() {
            return Randomly.fromList(Arrays.asList(values()));
        }

        // Join keys and grouping keys are mostly integers, so that equal values meet often.
        public static SparkDataType getRandomColumnType() {
            return Randomly.fromOptions(INTEGER, INTEGER, INTEGER, BIGINT, DECIMAL, DECIMAL, STRING, STRING, DOUBLE,
                    BOOLEAN, DATE, TIMESTAMP);
        }
    }

    public static class SparkColumn extends AbstractTableColumn<SparkTable, SparkDataType> {
        public SparkColumn(String name, SparkTable table, SparkDataType type) {
            super(name, table, type);
        }
    }

    public static class SparkTables extends AbstractTables<SparkTable, SparkColumn> {
        public SparkTables(List<SparkTable> tables) {
            super(tables);
        }
    }

    public static class SparkTable extends AbstractRelationalTable<SparkColumn, TableIndex, SparkGlobalState> {
        public SparkTable(String name, List<SparkColumn> columns, boolean isView) {
            super(name, columns, Collections.emptyList(), isView);
        }
    }

    public SparkSchema(List<SparkTable> databaseTables) {
        super(databaseTables);
    }

    public static SparkSchema fromConnection(SQLConnection con, String databaseName) throws SQLException {
        List<SparkTable> databaseTables = new ArrayList<>();
        List<String> tableNames = getTableNames(con);
        for (String tableName : tableNames) {
            List<SparkColumn> databaseColumns = getTableColumns(con, tableName);
            boolean isView = matchesViewName(tableName);
            SparkTable t = new SparkTable(tableName, databaseColumns, isView);
            for (SparkColumn c : databaseColumns) {
                c.setTable(t);
            }
            databaseTables.add(t);
        }
        return new SparkSchema(databaseTables);
    }

    private static List<String> getTableNames(SQLConnection con) throws SQLException {
        List<String> tableNames = new ArrayList<>();
        try (Statement s = con.createStatement()) {
            ResultSet tableRs = s.executeQuery("SHOW TABLES");
            while (tableRs.next()) {
                // Spark SHOW TABLES output: database, tableName, isTemporary
                String tableName = tableRs.getString("tableName");
                tableNames.add(tableName);
            }
        }
        return tableNames;
    }

    private static List<SparkColumn> getTableColumns(SQLConnection con, String tableName) throws SQLException {
        List<SparkColumn> columns = new ArrayList<>();
        try (Statement s = con.createStatement()) {
            try (ResultSet rs = s.executeQuery(String.format("DESCRIBE %s", tableName))) {
                while (rs.next()) {
                    String columnName = rs.getString("col_name");
                    String dataType = rs.getString("data_type");
                    // The columns end at the first empty or "#" row: the sections after it (partitioning, column
                    // default values) name columns again.
                    if (columnName.startsWith("#") || columnName.isEmpty()) {
                        break;
                    }

                    columns.add(new SparkColumn(columnName, null, getColumnType(dataType)));
                }
            }
        }
        return columns;
    }

    private static SparkDataType getColumnType(String typeString) {
        String upper = typeString.toUpperCase();
        if (upper.startsWith("STRING") || upper.startsWith("VARCHAR") || upper.startsWith("CHAR")) {
            return SparkDataType.STRING;
        }
        if (upper.startsWith("BIGINT")) {
            return SparkDataType.BIGINT;
        }
        if (upper.startsWith("INT") || upper.startsWith("SMALLINT") || upper.startsWith("TINYINT")) {
            return SparkDataType.INTEGER;
        }
        if (upper.startsWith("DECIMAL")) {
            return SparkDataType.DECIMAL;
        }
        if (upper.startsWith("DOUBLE") || upper.startsWith("FLOAT")) {
            return SparkDataType.DOUBLE;
        }
        if (upper.startsWith("BOOLEAN")) {
            return SparkDataType.BOOLEAN;
        }
        if (upper.startsWith("TIMESTAMP")) {
            return SparkDataType.TIMESTAMP;
        }
        if (upper.startsWith("DATE")) {
            return SparkDataType.DATE;
        }
        return SparkDataType.STRING; // Fallback
    }

}
