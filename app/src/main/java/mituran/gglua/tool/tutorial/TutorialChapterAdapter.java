package mituran.gglua.tool.tutorial;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;


import java.util.List;

import mituran.gglua.tool.R;

public class TutorialChapterAdapter extends RecyclerView.Adapter<TutorialChapterAdapter.ViewHolder> {

    private List<TutorialChapter> chapters;
    private OnChapterClickListener listener;
    private final java.util.ArrayList<Integer> matches = new java.util.ArrayList<>();
    private final java.util.ArrayList<String> index = new java.util.ArrayList<>();

    public interface OnChapterClickListener {
        void onChapterClick(int position);
    }

    public TutorialChapterAdapter(List<TutorialChapter> chapters, OnChapterClickListener listener) {
        this.chapters = chapters;
        this.listener = listener;
        for (TutorialChapter chapter : chapters) {
            String content = chapter.getContent().replaceAll("!\\[([^\\]]*)\\]\\(asset://[^)]*\\)", "$1");
            index.add((chapter.getTitle() + "\n" + content).toLowerCase(java.util.Locale.ROOT));
        }
        filter("");
    }

    void filter(String query) {
        matches.clear();
        String key = query.trim().toLowerCase(java.util.Locale.ROOT);
        for (int i = 0; i < index.size(); i++) {
            if (index.get(i).contains(key)) matches.add(i);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_tutorial__chapter, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        int chapter = matches.get(position);
        holder.titleText.setText(chapters.get(chapter).getTitle().replaceFirst("^第[一二三四五六七八九十0-9]+章[：: ]*", ""));
        holder.subtitleText.setText(String.format(java.util.Locale.ROOT, "%02d", chapter + 1));
        holder.itemView.setOnClickListener(v -> listener.onChapterClick(chapter));
    }

    @Override public int getItemCount() { return matches.size(); }

    static class ViewHolder extends RecyclerView.ViewHolder {
        TextView titleText;
        TextView subtitleText;

        ViewHolder(View view) {
            super(view);
            titleText = view.findViewById(R.id.chapter_title);
            subtitleText = view.findViewById(R.id.chapter_subtitle);
        }
    }
}
