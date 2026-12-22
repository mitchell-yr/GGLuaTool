package mituran.gglua.tool.apktools;

import android.R.attr;
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.value.ValueType;
import org.junit.Test;
import java.io.*;
import java.util.zip.ZipFile;

import static org.junit.Assert.*;

public class ManifestModifierTest {
    private ManifestModifier fixture() throws Exception {
        try (ZipFile zip = new ZipFile(System.getProperty("apk.fixture"))) {
            return ManifestModifier.read(zip.getInputStream(zip.getEntry("AndroidManifest.xml")));
        }
    }

    private AndroidManifestBlock readBack(ManifestModifier editor) throws Exception {
        return AndroidManifestBlock.load(new ByteArrayInputStream(editor.encode()));
    }

    private static String string(ResXmlElement node, int key) {
        return node.searchAttributeByResourceId(key).getValueAsString();
    }

    @Test public void launcherAndAliasInheritCorrectRenderingMode() throws Exception {
        ManifestModifier editor = fixture();
        ManifestModifier.LauncherEntryInfo info = editor.analyzeLauncherEntries();
        assertTrue(info.hasMultipleEntries);
        assertEquals("test.apkfixture.Home", info.getHwEntry().activityName);
        assertEquals(".Fallback", info.getSwEntry().activityName);
        editor.removeActivity("test.apkfixture.Fallback");
        assertFalse(editor.analyzeLauncherEntries().hasMultipleEntries);
        assertNotNull(readBack(editor).getApplicationElement().getElement("activity"));
        assertNull(readBack(editor).getApplicationElement().getElement("activity-alias"));
    }

    @Test public void editTypedAttributesWithoutLosingMetadata() throws Exception {
        ManifestModifier editor = fixture();
        editor.setVersionName("3.5 β");
        editor.setVersionCode("501");
        editor.setApplicationLabel("测试 & <工具> 🚀");
        editor.setActivityHardwareAccelerated(".Home", false);
        AndroidManifestBlock result = readBack(editor);
        assertEquals(Integer.valueOf(501), result.getVersionCode());
        assertEquals("3.5 β", result.getVersionName());
        assertEquals("测试 & <工具> 🚀", result.getApplicationLabelString());
        ResXmlElement home = result.getApplicationElement().getElement("activity");
        assertEquals(result.getApplicationLabelString(), string(home, attr.label));
        assertEquals(ValueType.REFERENCE, home.getElement("meta-data").searchAttributeByResourceId(attr.value).getValueType());
        assertEquals(ValueType.BOOLEAN, home.searchAttributeByResourceId(attr.hardwareAccelerated).getValueType());
        assertFalse(home.searchAttributeByResourceId(attr.hardwareAccelerated).getValueAsBoolean());
        assertEquals(Integer.valueOf(35), result.getTargetSdkVersion());
    }

    @Test public void packageRenameHonoursBoundariesAndComponentReferences() throws Exception {
        ManifestModifier editor = fixture();
        editor.setPackageName("demo.newpackage.longer");
        AndroidManifestBlock result = readBack(editor);
        assertEquals("demo.newpackage.longer", result.getPackageName());
        ResXmlElement app = result.getApplicationElement();
        assertEquals("demo.newpackage.longer.Home", string(app.getElement("activity"), attr.name));
        assertEquals(".Software", string(app.getElement("activity-alias"), attr.targetActivity));
        assertEquals("demo.newpackage.longer.data;test.apkfixtureExtra.frozen",
                string(app.getElement("provider"), attr.authorities));
        assertEquals("demo.newpackage.longer", string(result.getManifestElement().getElement("instrumentation"), attr.targetPackage));
        ResXmlElement receiver = app.getElement("receiver");
        assertEquals("demo.newpackage.longer.Events", string(receiver, attr.name));
        var actions = receiver.getElement("intent-filter").listElements("action");
        assertEquals("demo.newpackage.longer.EVENT", string(actions.get(0), attr.name));
        assertEquals("android.intent.action.BOOT_COMPLETED", string(actions.get(1), attr.name));
        assertNotNull(result.getApplicationLabelReference());
    }

    @Test public void removingTargetKeepsImplementationForAlias() throws Exception {
        AndroidManifestBlock doc = readBack(fixture());
        doc.getApplicationElement().getElement("activity-alias")
                .searchAttributeByResourceId(attr.targetActivity).setValueAsString(".Home");
        doc.refresh();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        doc.writeBytes(output);
        ManifestModifier editor = ManifestModifier.read(new ByteArrayInputStream(output.toByteArray()));
        editor.removeActivity(".Home");
        assertEquals(1, editor.analyzeLauncherEntries().launcherActivities.size());
        assertEquals(".Fallback", editor.analyzeLauncherEntries().getHwEntry().activityName);
        assertNotNull(readBack(editor).getApplicationElement().getElement("activity").getElement("meta-data"));
    }

    @Test public void malformedInputIsRejected() {
        for (byte[] invalid : new byte[][]{new byte[0], new byte[20], {3,0,8,0,8,0,0,0}}) {
            assertThrows(IOException.class, () -> ManifestModifier.read(new ByteArrayInputStream(invalid)));
        }
    }
}
