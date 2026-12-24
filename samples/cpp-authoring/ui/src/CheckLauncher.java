package mituran.gglua.tool.cppstudio;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import java.io.IOException;
import java.nio.file.Files;

/** Explicit foreground launch on devices that restrict background activity starts. */
public final class CheckLauncher extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            String resume = getIntent() == null ? null : getIntent().getStringExtra("resumePath");
            String path = resume == null || resume.isEmpty()
                    ? Files.createTempDirectory(getCacheDir().toPath(), "recipe-").toString() : resume;
            startActivity(new Intent(this, CppProjectActivity.class).putExtra("path", path));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        finish();
    }
}
