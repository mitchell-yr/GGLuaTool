package mituran.gglua.tool;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

/**
 * Projects live in the shared GGtool directory, so their listing and all write
 * operations depend on the same storage grant. Keep the check in one place:
 * reading directory entries without this grant can succeed while opening the
 * project metadata fails, which used to make the list silently appear empty.
 */
final class ProjectStorageAccess {
    private ProjectStorageAccess() {}

    /**
     * API 30+ uses the "all files" app-op; older releases need the legacy
     * read/write runtime permissions. Kept free of Android calls for unit tests.
     */
    static boolean canAccessProjects(int sdk, boolean allFilesAccess,
                                     boolean readGranted, boolean writeGranted) {
        if (sdk >= Build.VERSION_CODES.R) return allFilesAccess;
        return readGranted && writeGranted;
    }

    static boolean isGranted(Context context) {
        boolean read = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
        boolean write = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
        boolean allFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && Environment.isExternalStorageManager();
        return canAccessProjects(Build.VERSION.SDK_INT, allFiles, read, write);
    }

    /** Opens the most direct available authorization screen for this Android version. */
    static void request(Activity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent app = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + activity.getPackageName()));
            try {
                activity.startActivity(app);
            } catch (ActivityNotFoundException missingAppPage) {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
            return;
        }
        ActivityCompat.requestPermissions(activity, new String[]{
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
        }, MainActivity.PERMISSION_REQUEST_CODE);
    }
}
