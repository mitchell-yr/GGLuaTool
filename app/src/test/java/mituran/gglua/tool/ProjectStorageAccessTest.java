package mituran.gglua.tool;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ProjectStorageAccessTest {
    @Test public void android11AndNewerUseAllFilesAccess() {
        assertTrue(ProjectStorageAccess.canAccessProjects(30, true, false, false));
        assertFalse(ProjectStorageAccess.canAccessProjects(30, false, true, true));
        assertTrue(ProjectStorageAccess.canAccessProjects(35, true, false, false));
        assertFalse(ProjectStorageAccess.canAccessProjects(35, false, true, true));
    }

    @Test public void olderAndroidRequiresBothLegacyStorageGrants() {
        assertTrue(ProjectStorageAccess.canAccessProjects(29, false, true, true));
        assertFalse(ProjectStorageAccess.canAccessProjects(29, false, true, false));
        assertFalse(ProjectStorageAccess.canAccessProjects(29, false, false, true));
        assertTrue(ProjectStorageAccess.canAccessProjects(28, false, true, true));
        assertFalse(ProjectStorageAccess.canAccessProjects(28, false, true, false));
    }
}
