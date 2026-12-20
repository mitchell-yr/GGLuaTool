package mituran.gglua.tool.VisualLuaScriptEditor.luaksh;

import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.util.List;

final class CodeBlockAdapter extends RecyclerView.Adapter<CodeBlockAdapter.Holder> {
    interface Actions {
        void edit(int source);
        void more(int source);
    }

    private final Actions actions;
    final BlockRows rows;
    private boolean tree;

    CodeBlockAdapter(List<CodeBlock> blocks, BlockStyle style, Actions actions) {
        rows = new BlockRows(blocks);
        this.actions = actions;
        tree = style == BlockStyle.TREE;
    }

    void style(BlockStyle style) {
        tree = style == BlockStyle.TREE;
        if (!tree) rows.folded.clear();
        refresh();
    }

    void updateCodeBlocks(List<CodeBlock> blocks) {
        rows.reset(blocks);
        notifyDataSetChanged();
    }

    void refresh() {
        rows.rebuild();
        notifyDataSetChanged();
    }

    @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        BlockRowView row = new BlockRowView(parent.getContext());
        row.setLayoutParams(new RecyclerView.LayoutParams(-1,-2));
        return new Holder(row);
    }

    @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
        int i = rows.visible.get(position);
        CodeBlock block = rows.at(i);
        BlockRowView row = (BlockRowView) holder.itemView;
        row.bind(rows, i, tree, () -> {
            if (!rows.folded.add(block)) rows.folded.remove(block);
            rows.selected = block;
            refresh();
        }, () -> {
            rows.selected = block;
            notifyDataSetChanged();
            actions.edit(i);
        });
        row.setOnClickListener(v -> {
            if (rows.selected == block) actions.edit(i);
            else {
                rows.selected = block;
                notifyDataSetChanged();
            }
        });
        row.setOnLongClickListener(v -> {
            rows.selected = block;
            notifyDataSetChanged();
            actions.more(i);
            return true;
        });
    }

    @Override public int getItemCount() { return rows.visible.size(); }

    static final class Holder extends RecyclerView.ViewHolder {
        Holder(BlockRowView row) { super(row); }
    }
}
