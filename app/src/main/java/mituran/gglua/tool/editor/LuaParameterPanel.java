package mituran.gglua.tool.editor;

import android.content.Context;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

import mituran.gglua.tool.R;

/** A scrollable parameter list below the completion's fixed insertion target. */
public final class LuaParameterPanel extends ScrollView {
    private String boundSignature;
    private boolean boundDark;

    public LuaParameterPanel(Context context, AttributeSet attrs) {
        super(context, attrs);
        setNestedScrollingEnabled(false);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        // A drag inside a long signature belongs to this panel, not the candidate ListView.
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                && (canScrollVertically(1) || canScrollVertically(-1))) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        return super.onTouchEvent(event);
    }

    int fitHeight(int width, int available) {
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED);
        scrollTo(0, 0);
        if (getMeasuredHeight() <= available) return getMeasuredHeight();
        ViewGroup rows = findViewById(R.id.completion_parameters);
        int height = getPaddingTop() + getPaddingBottom();
        for (int i = 0; i < rows.getChildCount(); i++) {
            int next = height + rows.getChildAt(i).getMeasuredHeight();
            if (next > available) return i == 0 ? available : height;
            height = next;
        }
        return height;
    }

    void bind(String signature, boolean dark, int ink, int muted, int blue) {
        if (signature.equals(boundSignature) && dark == boundDark) return;
        boundSignature = signature;
        boundDark = dark;
        setBackgroundColor(dark ? 0xff192337 : 0xfff8faff);
        ViewGroup rows = findViewById(R.id.completion_parameters);
        rows.removeAllViews();
        List<LuaParameter> parameters = LuaParameter.parse(signature);
        if (parameters.isEmpty()) {
            TextView empty = new TextView(getContext());
            empty.setText("无需参数");
            empty.setTextColor(muted);
            empty.setTextSize(12);
            empty.setPadding(dp(32), dp(2), 0, dp(2));
            rows.addView(empty);
        }
        LayoutInflater inflater = LayoutInflater.from(getContext());
        for (LuaParameter parameter : parameters) {
            View row = inflater.inflate(R.layout.item_lua_parameter, rows, false);
            TextView index = row.findViewById(R.id.parameter_index);
            TextView name = row.findViewById(R.id.parameter_name);
            TextView status = row.findViewById(R.id.parameter_status);
            TextView value = row.findViewById(R.id.parameter_default);
            index.setText(String.valueOf(rows.getChildCount() + 1));
            index.setTextColor(dark ? 0xff9daeca : 0xff73829c);
            name.setText(parameter.name);
            name.setTextColor(ink);
            status.setText(parameter.defaultValue != null ? "默认" : parameter.name.equals("...")
                    ? "可变参数" : parameter.optional ? "可选" : "必填");
            status.setTextColor(parameter.optional ? muted : blue);
            if (parameter.defaultValue != null) {
                value.setText(parameter.defaultValue);
                value.setTextColor(parameter.defaultValue.startsWith("gg.")
                        ? (dark ? 0xff6be4cc : 0xff007560) : (dark ? 0xffc4adff : 0xff7041c4));
            } else {
                value.setVisibility(View.GONE);
            }
            rows.addView(row);
        }
        scrollTo(0, 0);
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
