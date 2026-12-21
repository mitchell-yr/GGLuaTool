package mituran.gglua.tool.framework;

import org.junit.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class FrameworkPluginClientTest {
    @Test
    public void acceptsCompatiblePluginWithOpenCapability() {
        Set<String> capabilities = new HashSet<>();
        capabilities.add(FrameworkPluginClient.CAPABILITY_OPEN);

        assertEquals(FrameworkPluginClient.State.COMPATIBLE,
                FrameworkPluginClient.evaluateState(1, 1, capabilities));
        assertEquals(FrameworkPluginClient.State.COMPATIBLE,
                FrameworkPluginClient.evaluateState(1, 3, capabilities));
        capabilities.add(FrameworkPluginClient.CAPABILITY_IMPORT_APK);
        assertEquals(FrameworkPluginClient.State.COMPATIBLE,
                FrameworkPluginClient.evaluateState(1, 1, capabilities));
    }

    @Test
    public void validatesRequestBoundPluginResults() {
        FrameworkPluginClient.Result ok = FrameworkPluginClient.validateResult(
                1, "request-1", "request-1", "ok", "done", null);
        assertEquals(true, ok.valid);
        assertEquals("ok", ok.status);
        assertEquals(false, FrameworkPluginClient.validateResult(
                1, "other", "request-1", "ok", null, null).valid);
        assertEquals(false, FrameworkPluginClient.validateResult(
                2, "request-1", "request-1", "ok", null, null).valid);
        assertEquals(false, FrameworkPluginClient.validateResult(
                1, "request-1", "request-1", "unknown", null, null).valid);
    }

    @Test
    public void requiresARequestIdBeforeAcceptingAnyResult() {
        assertEquals(false, FrameworkPluginClient.validateResult(
                1, "request-1", null, "ok", null, null).valid);
        assertEquals(false, FrameworkPluginClient.validateResult(
                1, " ", " ", "ok", null, null).valid);
    }

    @Test
    public void rejectsApiRangesOutsideHostVersion() {
        Set<String> capabilities = Collections.singleton(FrameworkPluginClient.CAPABILITY_OPEN);

        assertEquals(FrameworkPluginClient.State.INCOMPATIBLE_API,
                FrameworkPluginClient.evaluateState(2, 4, capabilities));
        assertEquals(FrameworkPluginClient.State.INVALID_PLUGIN_METADATA,
                FrameworkPluginClient.evaluateState(0, 0, capabilities));
    }

    @Test
    public void reportsMissingOpenCapability() {
        assertEquals(FrameworkPluginClient.State.MISSING_OPEN_CAPABILITY,
                FrameworkPluginClient.evaluateState(1, 1, Collections.<String>emptySet()));
    }

    @Test
    public void rejectsMalformedMetadata() {
        assertEquals(FrameworkPluginClient.State.INVALID_PLUGIN_METADATA,
                FrameworkPluginClient.evaluateState(0, 1,
                        Collections.singleton(FrameworkPluginClient.CAPABILITY_OPEN)));
        assertEquals(FrameworkPluginClient.State.INVALID_PLUGIN_METADATA,
                FrameworkPluginClient.evaluateState(2, 1,
                        Collections.singleton(FrameworkPluginClient.CAPABILITY_OPEN)));
        assertEquals(FrameworkPluginClient.State.INVALID_PLUGIN_METADATA,
                FrameworkPluginClient.evaluateState(1, 1, null));
    }
}
