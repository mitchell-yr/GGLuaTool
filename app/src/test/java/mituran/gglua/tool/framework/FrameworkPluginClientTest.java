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
