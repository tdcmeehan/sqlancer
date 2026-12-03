package sqlancer.spark;

import java.util.HashSet;
import java.util.Set;

import sqlancer.SQLGlobalState;

public class SparkGlobalState extends SQLGlobalState<SparkOptions, SparkSchema> {

    // The tables that the database's INSERTs leave without rows.
    private final Set<String> keptEmpty = new HashSet<>();

    @Override
    protected SparkSchema readSchema() throws Exception {
        return SparkSchema.fromConnection(getConnection(), getDatabaseName());
    }

    public void keepEmpty(String tableName) {
        keptEmpty.add(tableName);
    }

    public boolean isKeptEmpty(String tableName) {
        return keptEmpty.contains(tableName);
    }
}
