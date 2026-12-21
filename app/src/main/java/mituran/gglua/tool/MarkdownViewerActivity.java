package mituran.gglua.tool;

// Markdown文档查看器

import android.os.Bundle;
import android.view.View;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import org.commonmark.node.Node;
import io.noties.markwon.Markwon;
import io.noties.markwon.html.HtmlPlugin;
import io.noties.markwon.image.ImagesPlugin;
import io.noties.markwon.linkify.LinkifyPlugin;
import mituran.gglua.tool.tutorial.MarkdownPreview;

public class MarkdownViewerActivity extends AppCompatActivity {
    private WebView webView;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_markdown_viewer);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        String title = getIntent().getStringExtra("title");
        String content = getIntent().getStringExtra("content");

        if (title != null) {
            getSupportActionBar().setTitle(title);
        }
        getSupportActionBar().setDisplayHomeAsUpEnabled(true);

        // Interactive documents stay entirely native. No JavaScript bridge is exposed to plugins.
        if (content != null) {
            Markwon markdown = Markwon.builder(this).usePlugin(ImagesPlugin.create())
                    .usePlugin(HtmlPlugin.create()).usePlugin(LinkifyPlugin.create()).build();
            Node document = markdown.parse(content);
            if (MarkdownPreview.hasRunner(document)) {
                findViewById(R.id.webview).setVisibility(View.GONE);
                findViewById(R.id.practice_scroll).setVisibility(View.VISIBLE);
                MarkdownPreview preview = findViewById(R.id.plugin_preview);
                preview.render(this, markdown, document, content);
                return;
            }
        }

        webView = findViewById(R.id.webview);
        webView.setWebViewClient(new WebViewClient());
        webView.getSettings().setJavaScriptEnabled(true);

        // 将Markdown转换为HTML显示
        String html = convertMarkdownToHtml(content);
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    private String convertMarkdownToHtml(String markdown) {
        // 简单的Markdown转HTML，实际项目建议使用第三方库如commonmark
        if (markdown == null) {
            markdown = "暂无文档";
        }

        // 基本转换
        markdown = markdown.replaceAll("### (.*)", "<h3>$1</h3>");
        markdown = markdown.replaceAll("## (.*)", "<h2>$1</h2>");
        markdown = markdown.replaceAll("# (.*)", "<h1>$1</h1>");
        markdown = markdown.replaceAll("\\*\\*(.*?)\\*\\*", "<strong>$1</strong>");
        markdown = markdown.replaceAll("\\*(.*?)\\*", "<em>$1</em>");
        markdown = markdown.replaceAll("`(.*?)`", "<code>$1</code>");
        markdown = markdown.replaceAll("\n\n", "</p><p>");
        markdown = markdown.replaceAll("- (.*)", "<li>$1</li>");

        String html = "<!DOCTYPE html>" +
                "<html>" +
                "<head>" +
                "<meta charset='UTF-8'>" +
                "<meta name='viewport' content='width=device-width, initial-scale=1.0'>" +
                "<style>" +
                "body{margin:0;padding:12px 20px 42px;color:#08152c;font:16px/1.78 sans-serif;overflow-wrap:anywhere}" +
                "h1,h2,h3{line-height:1.45;color:#08152c}h1{font-size:26px}h2{font-size:20px;margin-top:32px;border-bottom:1px solid #ced6e4;padding-bottom:8px}h3{font-size:17px}" +
                "a,code{color:#073ffd}code{font:14px/1.65 monospace;background:#eef4ff;padding:3px 5px}" +
                "pre,blockquote{margin:16px 0;background:#f3f7ff;border-left:3px solid #073ffd;padding:14px;overflow:auto}" +
                "img{max-width:100%}li,p{margin:12px 0}" +
                "</style>" +
                "</head>" +
                "<body>" +
                "<p>" + markdown + "</p>" +
                "</body>" +
                "</html>";

        return html;
    }
}
