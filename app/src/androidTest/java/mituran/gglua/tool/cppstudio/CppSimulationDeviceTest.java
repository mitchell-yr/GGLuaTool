package mituran.gglua.tool.cppstudio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

/** Verifies the packaged arm64 M4A simulation library against the M1 golden cases. */
@RunWith(AndroidJUnit4.class)
public class CppSimulationDeviceTest {
    private static final String GOOD =
            "{\"ggui\":2,\"event\":\"click\",\"id\":\"apply\",\"values\":{\"arm\":\"true\",\"speed\":\"75\"}}";

    @Test
    public void nativeSimulationMatchesM1GoldenAndFaultCases() {
        assertTrue("libggtool_sim.so was not packaged or loaded", CppSimulation.available());

        CppSimulation.Result base = CppSimulation.run(
                CppSimulation.BASE_OFFSET, "overlay-on", CppSimulation.NONE);
        assertTrue(base.ok && base.success());
        assertEquals(0, base.rc);
        assertEquals("updated 888 -> 900", base.output);
        assertEquals("none", base.stage);
        assertEquals(1, base.calls);
        assertEquals(1, base.reads);
        assertEquals(1, base.writes);
        assertEquals(1, base.verifications);
        assertEquals("word[3]: 888 → 900", base.dataChanges());

        CppSimulation.Result unique = CppSimulation.run(
                CppSimulation.UNIQUE, "overlay-on", CppSimulation.NONE);
        assertTrue(unique.ok && unique.success());
        assertEquals("verified 1200", unique.output);
        assertEquals("word[0]: 1121 → 1200", unique.dataChanges());

        CppSimulation.Result ui = CppSimulation.run(CppSimulation.UI, GOOD, CppSimulation.NONE);
        assertTrue(ui.ok && ui.success());
        assertEquals("applied 75", ui.output);
        assertEquals(1, ui.reads);
        assertEquals(1, ui.writes);
        assertEquals(1, ui.verifications);
        assertEquals("word[1]: 555 → 75", ui.dataChanges());

        CppSimulation.Result malformed = CppSimulation.run(CppSimulation.UI, "{", CppSimulation.NONE);
        assertTrue(malformed.ok);
        assertEquals(10, malformed.rc);
        assertEquals("input: invalid UI", malformed.output);
        assertEquals("input", malformed.stage);
        assertEquals("坏输入不能进入业务函数", 0, malformed.calls);
        assertEquals("输入（input）", malformed.stageLabel());

        CppSimulation.Result legacy = CppSimulation.run(CppSimulation.UI, "overlay-on", CppSimulation.NONE);
        assertTrue(legacy.ok && legacy.success());
        assertEquals("idle", legacy.output);
        assertEquals(1, legacy.calls);
        assertEquals(0, legacy.reads + legacy.writes + legacy.verifications);

        CppSimulation.Result tick = CppSimulation.run(CppSimulation.UI,
                "{\"ggui\":2,\"values\":{\"arm\":\"true\",\"speed\":\"75\"}}", CppSimulation.NONE);
        assertTrue(tick.ok && tick.success());
        assertEquals("idle", tick.output);
        assertEquals(0, tick.writes);

        CppSimulation.Result change = CppSimulation.run(CppSimulation.UI,
                "{\"ggui\":2,\"id\":\"apply\",\"event\":\"change\",\"values\":{\"arm\":\"true\"}}",
                CppSimulation.NONE);
        assertTrue(change.ok && change.success());
        assertEquals("idle", change.output);
        assertEquals(0, change.writes);

        CppSimulation.Result off = CppSimulation.run(CppSimulation.UI,
                "{\"ggui\":2,\"event\":\"click\",\"id\":\"apply\",\"values\":{\"arm\":\"false\"}}",
                CppSimulation.NONE);
        assertTrue(off.ok);
        assertEquals(50, off.rc);
        assertEquals("refused: arm is OFF", off.output);
        assertEquals("refused", off.stage);
        assertEquals(0, off.writes);

        CppSimulation.Result range = CppSimulation.run(CppSimulation.UI,
                "{\"ggui\":2,\"event\":\"click\",\"id\":\"apply\",\"values\":{\"arm\":\"true\",\"speed\":\"101\"}}",
                CppSimulation.NONE);
        assertTrue(range.ok);
        assertEquals(15, range.rc);
        assertEquals("parameter: speed out of range", range.output);
        assertEquals("parameter", range.stage);
        assertEquals(0, range.reads + range.writes);

        assertEquals("读取失败", rc(CppSimulation.UI, CppSimulation.READ, 30));
        assertEquals("写入被拒", rc(CppSimulation.UI, CppSimulation.WRITE, 32));
        assertEquals("恢复失败 · 值可能已变", rc(CppSimulation.UI, CppSimulation.RESTORE, 32));
        assertEquals("写后读回失败", rc(CppSimulation.UI, CppSimulation.VERIFY, 33));
        assertEquals("写后读回不一致", rc(CppSimulation.UI, CppSimulation.MISMATCH, 34));
        assertEquals("旧值不符", rc(CppSimulation.BASE_OFFSET, CppSimulation.OLD_VALUE, 31));
        assertEquals("没有候选", rc(CppSimulation.UNIQUE, CppSimulation.NO_CANDIDATE, 21));
        assertEquals("多个候选", rc(CppSimulation.UNIQUE, CppSimulation.MULTIPLE, 22));
        assertEquals("达到候选上限", rc(CppSimulation.UNIQUE, CppSimulation.TRUNCATED, 23));
        assertEquals("邻值读取失败", rc(CppSimulation.UNIQUE, CppSimulation.NEIGHBOR, 30));
        CppSimulation.Result scan = CppSimulation.run(
                CppSimulation.UNIQUE, "overlay-on", CppSimulation.SCAN);
        assertTrue(scan.ok);
        assertEquals(30, scan.rc);
        assertEquals("read: scan failed", scan.output);
        assertEquals("read", scan.stage);
        assertEquals(0, scan.writes);

        CppSimulation.Result restore = CppSimulation.run(
                CppSimulation.UI, GOOD, CppSimulation.RESTORE);
        assertEquals("write: restore failed; value may have changed", restore.output);
        assertEquals("write", restore.stage);
        assertEquals(1, restore.writes);
        assertEquals("word[1]: 555 → 75", restore.dataChanges());
        assertFalse(restore.success());

        CppSimulation.Result mismatch = CppSimulation.run(
                CppSimulation.UI, GOOD, CppSimulation.MISMATCH);
        assertEquals("verify: mismatch after update", mismatch.output);
        assertEquals("verify", mismatch.stage);
        assertEquals("验证（verify）", mismatch.stageLabel());
        assertFalse(mismatch.success());
        assertEquals(34, mismatch.rc);

        CppSimulation.Result unsupported = CppSimulation.run(
                CppSimulation.UI, GOOD, CppSimulation.OLD_VALUE);
        assertFalse(unsupported.ok);
        assertEquals("该示例未覆盖所选故障场景", unsupported.error);
    }

    private static String rc(CppSimulation.Scenario scenario, CppSimulation.Fault fault, int expected) {
        CppSimulation.Result result = CppSimulation.run(scenario, GOOD, fault);
        if (scenario != CppSimulation.UI) result = CppSimulation.run(scenario, "overlay-on", fault);
        assertTrue("request should be valid: " + result.error, result.ok);
        assertFalse(fault.label + " must not succeed", result.success());
        assertEquals(fault.label, expected, result.rc);
        return fault.label;
    }

}
