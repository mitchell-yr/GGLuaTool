package mituran.gglua.tool.plugin;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.switchmaterial.SwitchMaterial;

import java.util.List;

import mituran.gglua.tool.R;
import mituran.gglua.tool.model.Plugin;

public class PluginAdapter extends RecyclerView.Adapter<PluginAdapter.ViewHolder> {
    private Plugin expanded;
    private List<Plugin> plugins;
    private OnPluginActionListener listener;

    public interface OnPluginActionListener {
        void onEnableChanged(Plugin plugin, boolean enabled);
        void onItemClick(Plugin plugin);
        void onActionClick(Plugin plugin, View view);
        void onDocumentClick(Plugin plugin);
    }

    public PluginAdapter(Context context, List<Plugin> plugins, OnPluginActionListener listener) {

        this.plugins = plugins;
        this.listener = listener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_plugin, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Plugin plugin = plugins.get(position);

        //空值判断，防止 getName() 为 null
        String name = plugin.getName();
        holder.tvName.setText(name != null ? name : "未知插件");

        //防止 Version 为 null (尽管字符串拼接通常没问题，但严谨起见)
        String version = plugin.getVersion();
        holder.tvVersion.setText("v" + (version != null ? version : "未知版本"));

        boolean open = expanded == plugin;
        holder.details.setVisibility(open ? View.VISIBLE : View.GONE);
        holder.viewIndicator.setVisibility(open ? View.VISIBLE : View.INVISIBLE);
        holder.cardPlugin.setBackgroundResource(open ? R.color.blue_wash : R.color.white);
        holder.chevron.setRotation(open ? 180 : 0);
        holder.chevron.setContentDescription(open ? "收起" : "展开");
        String description = plugin.getDescription();
        holder.tvDescription.setText(description == null || description.isEmpty() ? "暂无描述" : description);
        holder.heading.setOnClickListener(v -> {
            Plugin previous = expanded;
            expanded = previous == plugin ? null : plugin;
            int old = previous == null ? -1 : plugins.indexOf(previous);
            if (old >= 0 && previous != plugin) notifyItemChanged(old);
            int pos = plugins.indexOf(plugin);
            if (pos >= 0) notifyItemChanged(pos);
            if (listener != null) listener.onItemClick(plugin);
        });
        holder.switchEnable.setOnCheckedChangeListener(null);
        holder.switchEnable.setChecked(plugin.isEnable());
        holder.tvStatus.setText(plugin.isEnable() ? "已启用" : "已停用");
        holder.switchEnable.setOnCheckedChangeListener((button, checked) -> {
            holder.tvStatus.setText(checked ? "已启用" : "已停用");
            if (listener != null) listener.onEnableChanged(plugin, checked);
        });

        // 操作按钮
        holder.btnAction.setOnClickListener(v -> {
            if (listener != null) {
                listener.onActionClick(plugin, v);
            }
        });

        // 使用文档按钮
        holder.btnDocument.setOnClickListener(v -> {
            if (listener != null) {
                listener.onDocumentClick(plugin);
            }
        });
    }

    @Override
    public int getItemCount() {
        return plugins != null ? plugins.size() : 0;
    }

    public void updatePlugins(List<Plugin> newPlugins) {
        this.plugins = newPlugins;
        notifyDataSetChanged();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        View cardPlugin, heading, details, chevron;
        View viewIndicator;
        ImageView ivPluginIcon;
        TextView tvName, tvVersion, tvStatus, tvDescription;
        View btnAction, btnDocument;
        SwitchMaterial switchEnable;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            cardPlugin = itemView.findViewById(R.id.card_plugin);
            viewIndicator = itemView.findViewById(R.id.view_indicator);
            ivPluginIcon = itemView.findViewById(R.id.iv_plugin_icon);
            tvName = itemView.findViewById(R.id.tv_plugin_name);
            tvVersion = itemView.findViewById(R.id.tv_plugin_version);
            tvStatus = itemView.findViewById(R.id.tv_status);
            tvDescription = itemView.findViewById(R.id.tv_plugin_description);
            heading = itemView.findViewById(R.id.plugin_heading);
            details = itemView.findViewById(R.id.plugin_details);
            chevron = itemView.findViewById(R.id.plugin_chevron);
            btnAction = itemView.findViewById(R.id.btn_action);
            btnDocument = itemView.findViewById(R.id.btn_document);
            switchEnable = itemView.findViewById(R.id.switch_enable);
        }
    }
}