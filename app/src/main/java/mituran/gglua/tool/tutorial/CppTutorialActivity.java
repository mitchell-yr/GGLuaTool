package mituran.gglua.tool.tutorial;

import android.os.Bundle;
import android.util.Log;

import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

import io.noties.markwon.Markwon;
import io.noties.markwon.ext.tables.TablePlugin;
import mituran.gglua.tool.R;

/** Built-in, offline C++ module authoring manual with tables and chapter search. */
public class CppTutorialActivity extends AppCompatActivity {
    private static final String TAG = "CppTutorial";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_tutorial);

        Markwon markdown = Markwon.builder(this).usePlugin(TablePlugin.create(this)).build();
        List<TutorialChapter> chapters;
        try {
            chapters = CppTutorialManual.load(this);
        } catch (IOException failure) {
            Log.w(TAG, "Cannot load " + CppTutorialManual.ASSET, failure);
            chapters = Collections.singletonList(new TutorialChapter(
                    "内置教程不可用",
                    "# 内置教程不可用\n\n没能读取安装包内的 C++ 教程资源。请确认安装包完整后重试。"));
        }
        new TutorialReader(this, CppTutorialManual.TITLE, chapters, markdown, false);
    }
}
