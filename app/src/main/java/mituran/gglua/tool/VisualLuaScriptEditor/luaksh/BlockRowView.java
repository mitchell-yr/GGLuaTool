package mituran.gglua.tool.VisualLuaScriptEditor.luaksh;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;
import static mituran.gglua.tool.VisualLuaScriptEditor.luaksh.CodeBlockType.*;

final class BlockRowView extends LinearLayout {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density = getResources().getDisplayMetrics().density;
    private final LinearLayout content;
    private BlockRows rows;
    private int source, color, depth;
    private boolean tree, branch, selected, closed;
    private int jointColor;
    private static final int BLUE = 0xff073ffd, MUTED = 0xff64728b;

    BlockRowView(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setWillNotDraw(false);
        content = new LinearLayout(context);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setOrientation(HORIZONTAL);
    }

    private int dp(int n) { return Math.round(n * density); }

    static int tint(CodeBlockType t) {
        if (t == IF || t.isBlockMiddle()) return 0xff703abd;
        if (t == PRINT || t.name().startsWith("GG_")) return 0xff067761;
        if (t == COMMENT) return 0xff586883;
        if (t.isBlockStart() || t == BREAK) return 0xff006b94;
        return 0xff3058c8;
    }

    private TextView text(String value, int size, int tint, boolean mono) {
        TextView t = new TextView(getContext());
        t.setText(value);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setTextColor(tint);
        t.setTextSize(size);
        t.setTypeface(mono ? Typeface.MONOSPACE : Typeface.DEFAULT_BOLD);
        return t;
    }

    void bind(BlockRows model, int index, boolean tree, Runnable fold, Runnable edit) {
        rows = model;
        source = index;
        this.tree = tree;
        CodeBlock block = rows.at(index);
        CodeBlockType type = block.getType();
        selected = block == rows.selected;
        branch = rows.endOf(index) >= 0;
        closed = rows.folded.contains(block);
        int parent = rows.parentOf(index);
        boolean end = type.isBlockEnd() && parent >= 0;
        CodeBlockType scope = end ? rows.at(parent).getType() : type;
        color = tint(scope);
        jointColor = Color.TRANSPARENT;
        if (!tree && index > 0 && rows.at(index-1).getType() != MAIN_START) {
            int above = index - 1;
            if (rows.at(above).getType().isBlockEnd() && rows.parentOf(above) >= 0) above = rows.parentOf(above);
            jointColor = tint(rows.at(above).getType());
        }
        depth = Math.min(6, Math.max(0, block.getIndentLevel()));
        removeAllViews();
        content.removeAllViews();
        setMinimumHeight(dp(tree ? 36 : 48));
        setPadding(0, dp(tree ? 2 : 5), dp(12), dp(tree ? 2 : 3));
        int left = tree ? 50 + depth * 22 : 18 + depth * 16;
        if (tree) {
            int number = index + (rows.at(0).getType() == MAIN_START ? 0 : 1);
            addView(text(String.format(Locale.ROOT, "%02d", number), 11,
                    selected ? BLUE : MUTED, true), dp(38), -2);
            String mark = branch || end ? "" :
                    type == PRINT ? ">_" : type == VARIABLE_ASSIGN ? "=" :
                    type.isBlockMiddle() ? "↳" : type == LOCAL_VARIABLE ? "(x)" : "·";
            TextView toggle = text(mark, branch ? 17 : 12, branch ? Color.WHITE : color, false);
            toggle.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            toggle.setPadding(0,0,dp(branch ? 8 : 5),0);
            if (branch && fold != null) {
                toggle.setContentDescription(closed ? "展开代码段" : "折叠代码段");
                toggle.setOnClickListener(v -> fold.run());
            }
            addView(toggle, dp(left + 13 - 38), -1);
        } else {
            addView(new View(getContext()), dp(left + 10), 1);
        }
        content.setPadding(dp(3),0,dp(3),0);
        addView(content, -2, -2);
        for (CodeBlockStructure.Part part : block.getParts()) {
            boolean input = part.type == CodeBlockStructure.PartType.INPUT;
            String value = input ? (TextUtils.isEmpty(part.value) ? part.text : part.value) : part.text;
            if (!input) {
                if (type == LOCAL_VARIABLE) value = value.equals("=") ? (tree ? "=" : "为") : (tree ? "定义" : "设");
                if (type == VARIABLE_ASSIGN) value = value.equals("变量") ? "赋值" : "=";
                if (type == COMMENT) value = "注释";
                if (type == FUNCTION_START) value = value.replace("⚙️ ", "");
                if (end && type == END) value = scope == IF ? "结束判断" : scope == FUNCTION ? "结束函数" : "结束循环";
            }
            int fg = tree ? (input ? 0xff08152c : end ? MUTED : color) : input ? color : Color.WHITE;
            TextView t = text(value, 14, fg, input);
            t.setPadding(dp(input && !tree ? 6 : 3), dp(2), dp(input && !tree ? 6 : 3), dp(2));
            if (input && (!tree || selected)) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.WHITE);
                bg.setCornerRadius(dp(4));
                if (tree) bg.setStroke(dp(1), 0xffb8ceff);
                t.setBackground(bg);
            }
            if (input && edit != null) {
                t.setOnClickListener(v -> edit.run());
                t.setOnLongClickListener(v -> performLongClick());
            }
            LayoutParams lp = new LayoutParams(-2, -2);
            lp.setMargins(dp(1),0,dp(1),0);
            if (input) lp.weight = 1;
            content.addView(t, lp);
        }
        if (tree && closed) content.addView(text(" … " + (rows.endOf(index)-index) + " 行", 12, MUTED, false));
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        c.save();
        c.scale(density, density);
        float h = getHeight()/density, w = getWidth()/density;
        CodeBlockType type = rows.at(source).getType();
        if (tree && (selected || branch)) c.drawColor(selected ? 0xffe8f0ff : 0xfff5f8fd);
        paint.setStyle(Paint.Style.FILL);
        if (!tree) {
            paint.setColor(0xffd4e1ff);
            for (int x=8; x<w; x+=12) for (int y=6; y<h; y+=12) c.drawCircle(x,y,.75f,paint);
        }
        int p = rows.parentOf(source);
        if (type.isBlockMiddle() || type.isBlockEnd()) p = p < 0 ? -1 : rows.parentOf(p);
        for (int k = depth-1; k>=0 && p>=0; k--, p=rows.parentOf(p)) {
            paint.setColor(tint(rows.at(p).getType()));
            if (tree) {
                paint.setAlpha(120);
                float x = 50 + k*22;
                c.drawRect(x-0.75f,0,x+0.75f,h,paint);
                if (k == depth-1) c.drawRect(x,h/2-0.75f,x+12,h/2+0.75f,paint);
            } else c.drawRect(18+k*16,0,34+k*16,h,paint);
        }
        paint.setColor(color);
        if (tree) {
            float x = 50 + depth*22;
            if (branch) {
                c.drawRoundRect(x-8,h/2-8,x+8,h/2+8,4,4,paint);
                c.save();
                c.translate(x,h/2);
                if (closed) c.rotate(-90);
                paint.setColor(Color.WHITE);
                paint.setStrokeWidth(1.6f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(-3,-1.5f,0,1.5f,paint);
                c.drawLine(0,1.5f,3,-1.5f,paint);
                c.restore();
                paint.setColor(color);
            }
            if (type.isBlockMiddle() || type.isBlockEnd()) {
                paint.setAlpha(130);
                c.drawRect(x-.75f,0,x+.75f,type.isBlockEnd() ? h/2 : h,paint);
                if (type.isBlockEnd()) c.drawRect(x,h/2-1,x+8,h/2+1,paint);
            }
            if (selected) {
                paint.setColor(BLUE);
                c.drawRect(0,0,2,h,paint);
            }
        } else {
            float x = 18+depth*16;
            float right = Math.min(w-4,Math.max(x+126,content.getRight()/density+10));
            paint.setColor(jointColor);
            c.drawRect(x+15,0,x+39,4,paint);
            paint.setColor(color);
            path.reset();
            path.moveTo(x,0);
            path.lineTo(x+16,0); path.lineTo(x+20,4); path.lineTo(x+34,4); path.lineTo(x+38,0);
            path.lineTo(right-4,0); path.quadTo(right,0,right,4);
            path.lineTo(right,h-4); path.quadTo(right,h,right-4,h);
            path.lineTo(x,h); path.close();
            c.drawPath(path,paint);
            if (selected) paint.setColor(0xffffc42e);
            else paint.setColor(0x3308152c);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(selected ? 2.5f : 1);
            c.drawPath(path,paint);
        }
        c.restore();
    }
}
