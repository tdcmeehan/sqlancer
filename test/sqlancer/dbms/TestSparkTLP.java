package sqlancer.dbms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.Test;

import sqlancer.Main;

public class TestSparkTLP {

    private static void run(String oracle) {
        assumeTrue(TestConfig.isEnvironmentTrue(TestConfig.SPARK_ENV));
        assertEquals(0,
                Main.executeMain(new String[] { "--canonicalize-sql-strings", "false", "--random-seed", "0",
                        "--timeout-seconds", TestConfig.SECONDS, "--num-threads", "1", "--num-queries",
                        TestConfig.NUM_QUERIES, "--database-prefix", "spark" + oracle.toLowerCase() + "db", "spark",
                        "--ansi", "true", "--oracle", oracle }));
    }

    @Test
    public void testSparkTLPWhere() {
        run("TLPWhere");
    }

    @Test
    public void testSparkNoREC() {
        run("NoREC");
    }

    @Test
    public void testSparkTLPAggregate() {
        run("TLPAggregate");
    }

    @Test
    public void testSparkTLPGroupBy() {
        run("TLPGroupBy");
    }

    @Test
    public void testSparkTLPDistinct() {
        run("TLPDistinct");
    }

    @Test
    public void testSparkTLPHaving() {
        run("TLPHaving");
    }

    @Test
    public void testSparkEET() {
        run("EET");
    }
}
