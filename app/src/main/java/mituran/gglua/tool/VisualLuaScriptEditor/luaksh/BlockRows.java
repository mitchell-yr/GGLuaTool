package mituran.gglua.tool.VisualLuaScriptEditor.luaksh;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Visible positions are never used for editing, saving or diagnostics. */
final class BlockRows {
    final List<Integer> visible = new ArrayList<>();
    final Set<CodeBlock> folded = new HashSet<>();
    private List<CodeBlock> blocks;
    private int[] end, parent;
    CodeBlock selected;

    BlockRows(List<CodeBlock> blocks) {
        reset(blocks);
    }

    void reset(List<CodeBlock> blocks) {
        this.blocks = blocks;
        selected = null;
        folded.clear();
        rebuild();
    }

    void rebuild() {
        visible.clear();
        folded.retainAll(new HashSet<>(blocks));
        end = new int[blocks.size()];
        parent = new int[blocks.size()];
        Arrays.fill(end, -1);
        int open = -1;
        for (int i = 0; i < blocks.size(); i++) {
            CodeBlockType type = blocks.get(i).getType();
            parent[i] = open;
            if (type.isBlockStart()) open = i;
            if (type.isBlockEnd() && open >= 0) {
                end[open] = i;
                open = parent[open];
            }
        }
        for (int i = 0; i < blocks.size(); i++) {
            if (blocks.get(i).getType() == CodeBlockType.MAIN_START) continue;
            visible.add(i);
            if (end[i] >= 0 && folded.contains(blocks.get(i))) i = end[i];
        }
        if (!visible.contains(index())) selected = null;
    }

    int index() { return blocks.indexOf(selected); }
    int endOf(int i) { return end[i]; }
    int parentOf(int i) { return parent[i]; }
    CodeBlock at(int i) { return blocks.get(i); }

    int reveal(int i) {
        if (i < 0 || i >= blocks.size()) return -1;
        for (int p = parent[i]; p >= 0; p = parent[p]) folded.remove(at(p));
        selected = at(i);
        rebuild();
        return visible.indexOf(i);
    }

    // Move complete statements within one branch, including all nested statements.
    boolean move(boolean down) {
        int a = index();
        if (a < 0 || !movable(a)) return false;
        int b = Math.max(a, end[a]);
        int neighbor = down ? b + 1 : a - 1;
        if (neighbor < 0 || neighbor >= blocks.size()) return false;
        if (!down && at(neighbor).getType().isBlockEnd()) neighbor = parent[neighbor];
        if (neighbor < 0 || parent[a] != parent[neighbor] || !movable(neighbor)) return false;
        int last = Math.max(neighbor, end[neighbor]);
        Collections.rotate(blocks.subList(Math.min(a, neighbor), Math.max(b, last) + 1),
                (down ? -1 : 1) * (b - a + 1));
        rebuild();
        return true;
    }

    private boolean movable(int i) {
        CodeBlockType t = at(i).getType();
        return !t.isSpecialStartBlock() && !t.isBlockMiddle() && !t.isBlockEnd()
                && (!t.isBlockStart() || end[i] >= 0);
    }
}
