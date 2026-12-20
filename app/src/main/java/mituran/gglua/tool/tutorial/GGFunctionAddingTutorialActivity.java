package mituran.gglua.tool.tutorial;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;


import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import io.noties.markwon.Markwon;
import io.noties.markwon.image.ImageItem;
import io.noties.markwon.image.ImagesPlugin;
import io.noties.markwon.image.SchemeHandler;
import mituran.gglua.tool.R;

public class GGFunctionAddingTutorialActivity extends AppCompatActivity {

    private Markwon markwon;
    private List<TutorialChapter> chapters;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_tutorial);

        // ★ 初始化带图片支持的 Markwon
        initMarkwon();

        initChapters();
        new TutorialReader(this, "修改器函数添加教程", chapters, markwon);
    }

    // =====================================================
    // ★★★ 核心修改：初始化带本地图片支持的 Markwon ★★★
    // =====================================================
    private void initMarkwon() {
        final Context context = this;

        markwon = Markwon.builder(context)
                .usePlugin(ImagesPlugin.create(plugin -> {

                    // ────────────────────────────────────────────
                    // Scheme 1: file://
                    // 用于加载设备文件系统中的图片
                    // Markdown写法: ![说明](file:///sdcard/Pictures/demo.png)
                    // ────────────────────────────────────────────
                    plugin.addSchemeHandler(new SchemeHandler() {
                        @NonNull
                        @Override
                        public ImageItem handle(@NonNull String raw, @NonNull Uri uri) {
                            try {
                                String path = uri.getPath();
                                if (path == null) {
                                    throw new IllegalStateException("Invalid file path: " + raw);
                                }
                                InputStream is = new FileInputStream(new File(path));
                                return ImageItem.withDecodingNeeded(null, is);
                            } catch (Exception e) {
                                throw new IllegalStateException("Cannot open file: " + raw, e);
                            }
                        }

                        @NonNull
                        @Override
                        public Collection<String> supportedSchemes() {
                            return Collections.singleton("file");
                        }
                    });

                    // ────────────────────────────────────────────
                    // Scheme 2: asset://
                    // 用于加载 assets 文件夹中的图片
                    // Markdown写法: ![说明](asset://images/tutorial/step1.png)
                    // 对应文件:     assets/images/tutorial/step1.png
                    // ────────────────────────────────────────────
                    plugin.addSchemeHandler(new SchemeHandler() {
                        @NonNull
                        @Override
                        public ImageItem handle(@NonNull String raw, @NonNull Uri uri) {
                            try {
                                // 从 raw 字符串中提取 asset 路径
                                // "asset://images/demo.png" -> "images/demo.png"
                                String path = raw;
                                if (path.startsWith("asset://")) {
                                    path = path.substring("asset://".length());
                                }
                                // 移除可能的前导斜杠
                                while (path.startsWith("/")) {
                                    path = path.substring(1);
                                }
                                InputStream is = context.getAssets().open(path);
                                return ImageItem.withDecodingNeeded(null, is);
                            } catch (Exception e) {
                                throw new IllegalStateException("Cannot open asset: " + raw, e);
                            }
                        }

                        @NonNull
                        @Override
                        public Collection<String> supportedSchemes() {
                            return Collections.singleton("asset");
                        }
                    });

                    // ────────────────────────────────────────────
                    // Scheme 3: res://
                    // 用于加载 drawable / mipmap 资源中的图片
                    // Markdown写法: ![说明](res://drawable/ic_launcher)
                    //              ![说明](res://mipmap/ic_launcher)
                    // ────────────────────────────────────────────
                    plugin.addSchemeHandler(new SchemeHandler() {
                        @NonNull
                        @Override
                        public ImageItem handle(@NonNull String raw, @NonNull Uri uri) {
                            try {
                                // 解析格式: res://类型/资源名
                                // uri.getAuthority() = 类型 (drawable / mipmap)
                                // uri.getLastPathSegment() = 资源名
                                String resType = uri.getAuthority();   // "drawable" 或 "mipmap"
                                String resName = uri.getLastPathSegment(); // 资源名称

                                if (resType == null || resName == null) {
                                    throw new IllegalStateException(
                                            "Invalid res URI format. Use: res://drawable/name");
                                }

                                Resources res = context.getResources();
                                int resId = res.getIdentifier(
                                        resName, resType, context.getPackageName());

                                if (resId == 0) {
                                    throw new IllegalStateException(
                                            "Resource not found: " + resType + "/" + resName);
                                }

                                // 使用 Drawable 直接返回
                                Drawable drawable = ContextCompat.getDrawable(context, resId);
                                if (drawable != null) {
                                    drawable.setBounds(
                                            0, 0,
                                            drawable.getIntrinsicWidth(),
                                            drawable.getIntrinsicHeight()
                                    );
                                    return ImageItem.withResult(drawable);
                                }

                                // 如果 Drawable 方式失败，尝试 InputStream 方式
                                InputStream is = res.openRawResource(resId);
                                return ImageItem.withDecodingNeeded(null, is);

                            } catch (Exception e) {
                                throw new IllegalStateException(
                                        "Cannot load resource: " + raw, e);
                            }
                        }

                        @NonNull
                        @Override
                        public Collection<String> supportedSchemes() {
                            return Collections.singleton("res");
                        }
                    });

                }))
                .build();
    }

    private void initChapters() {
        chapters = new ArrayList<>();

        chapters.add(new TutorialChapter(
                "第一章：添加已有函数",
                "# 函数添加原理\n"+
                        "# \n"+
                        "# 函数添加\n"+
                        "本软件提供了一件添加功能，可以直接使用，如果你想自己添加，可以通过以下步骤\n"+
                        "1. 下载并学习如何使用mt管理器（安卓端）或apktool（windows端）或jeb2（windows端）等任意一款apk反编译、修改工具  \n"+
                        "2. 打开修改器apk的classes.dex，并打开android.ext.Script，找到  \n"+
                        "3. 在android.ext内新建一个类，名称为Script$xxx其中xxx为函数的名称 ，将 \n"+
                        "\n"
        ));

        chapters.add(new TutorialChapter(
                "第一章：制作自定义函数",
                "#smali与java\n"+
                        "#\n"+
                        "#\n"+
                        "#\n"
        ));
    }
}
