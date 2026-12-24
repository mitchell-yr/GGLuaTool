package mituran.gglua.tool.communityFragment;

import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import mituran.gglua.tool.R;
import mituran.gglua.tool.util.HttpHelper;
import mituran.gglua.tool.tutorial.CppTutorialActivity;
import mituran.gglua.tool.tutorial.EncryptTutorialActivity;
import mituran.gglua.tool.tutorial.GGFunctionAddingTutorialActivity;
import mituran.gglua.tool.tutorial.GGFunctionDocumentViewActivity;
import mituran.gglua.tool.tutorial.GGTutorialActivity;

public class CommunityFragment extends Fragment {

    private static final String TAG = "CommunityFragment";

    // ==================== 轮播图 ====================
    private ViewPager2 bannerViewPager;
    private LinearLayout indicatorContainer;
    private BannerAdapter bannerAdapter;
    private Handler autoScrollHandler = new Handler(Looper.getMainLooper());
    private Runnable autoScrollRunnable;
    private static final long BANNER_DELAY = 3000L; // 轮播间隔3秒

    // 本地默认轮播图
    private final int[] defaultBannerDrawables = {
            R.drawable.banner_default_1,
            R.drawable.banner_default_1,
            R.drawable.banner_default_1
    };

    // ==================== 教程 ====================
    private RecyclerView tutorialRecyclerView;

    // ==================== 脚本分享 ====================
    private RecyclerView scriptRecyclerView;
    private ScriptAdapter scriptAdapter;
    private ProgressBar scriptLoading;
    private TextView scriptEmpty;

    // ==================== 资源获取 ====================
    private RecyclerView resourceRecyclerView;
    private ResourceAdapter resourceAdapter;
    private ProgressBar resourceLoading;
    private TextView resourceEmpty;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_community, container, false);
        initViews(view);
        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        setupBanner();
        setupTutorials();
        setupScripts();
        setupResources();

        // 加载网络数据
        loadBannerData();
        loadScriptData();
        loadResourceData();
    }

    private void initViews(View view) {
        // 轮播图
        bannerViewPager = view.findViewById(R.id.banner_viewpager);
        indicatorContainer = view.findViewById(R.id.banner_indicator_container);

        view.findViewById(R.id.offline_retry).setOnClickListener(v -> {
            view.findViewById(R.id.community_offline).setVisibility(View.GONE);
            view.findViewById(R.id.community_banner).setVisibility(View.VISIBLE);
            loadBannerData();
            loadResourceData();
            loadScriptData();
        });
        view.findViewById(R.id.all_tutorials).setOnClickListener(v ->
                TutorialDirectory.show(requireContext()));
        tutorialRecyclerView = view.findViewById(R.id.tutorial_recyclerview);

        // 脚本分享
        scriptRecyclerView = view.findViewById(R.id.script_recyclerview);
        scriptLoading = view.findViewById(R.id.script_loading);
        scriptEmpty = view.findViewById(R.id.script_empty);
        view.findViewById(R.id.script_more).setOnClickListener(v -> {
            browse("脚本分享", scriptAdapter);
        });

        // 资源获取
        resourceRecyclerView = view.findViewById(R.id.resource_recyclerview);
        resourceLoading = view.findViewById(R.id.resource_loading);
        resourceEmpty = view.findViewById(R.id.resource_empty);
        view.findViewById(R.id.resource_more).setOnClickListener(v -> {
            browse("资源获取", resourceAdapter);
        });
    }

    // ================================================================
    //                       轮播图
    // ================================================================

    private void browse(String title, RecyclerView.Adapter<?> adapter) {
        android.app.Dialog dialog = new android.app.Dialog(requireContext(), R.style.BlueprintDialog);
        dialog.setContentView(R.layout.bp_browse);
        ((TextView) dialog.findViewById(R.id.browse_title)).setText(title);
        RecyclerView list = dialog.findViewById(R.id.browse_list);
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        list.setAdapter(adapter);
        if (adapter.getItemCount() == 0) {
            list.setVisibility(View.GONE);
            dialog.findViewById(R.id.browse_empty).setVisibility(View.VISIBLE);
        }
        dialog.setOnDismissListener(d -> list.setAdapter(null));
        dialog.show();
        mituran.gglua.tool.SheetBuilder.position(dialog, true);
    }

    private void showOffline() {
        View root = getView();
        if (root == null) return;
        root.findViewById(R.id.community_offline).setVisibility(View.VISIBLE);
        root.findViewById(R.id.community_banner).setVisibility(View.GONE);
    }

    private void setupBanner() {
        bannerAdapter = new BannerAdapter(defaultBannerDrawables);
        bannerAdapter.setOnBannerClickListener((item, position) -> {
            // ========== 轮播图点击事件预留 ==========
            // TODO: 在这里对接你的点击事件
            if (item.getLinkUrl() != null && !item.getLinkUrl().isEmpty()) {
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(item.getLinkUrl()));
                    startActivity(intent);
                } catch (Exception e) {
                    Toast.makeText(getContext(), "无法打开链接", Toast.LENGTH_SHORT).show();
                }
            } else {
                Toast.makeText(getContext(), "轮播图 " + (position + 1) + ": " + item.getTitle(),
                        Toast.LENGTH_SHORT).show();
            }
        });

        bannerViewPager.setAdapter(bannerAdapter);

        // 先设置本地默认轮播图
        List<BannerItem> defaultItems = new ArrayList<>();
        defaultItems.add(new BannerItem("", "", "GGlua工具箱"));
        defaultItems.add(new BannerItem("", "", "Lua脚本开发"));
        defaultItems.add(new BannerItem("", "", "社区交流"));
        bannerAdapter.setItems(defaultItems);

        // 设置到中间位置（实现"无限"轮播）
        int startPos = defaultItems.size() * 500;
        bannerViewPager.setCurrentItem(startPos, false);

        // 指示器
        setupIndicators(defaultItems.size());

        // 页面变化监听
        bannerViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updateIndicators(bannerAdapter.getRealPosition(position));
            }

            @Override
            public void onPageScrollStateChanged(int state) {
                // 拖拽时暂停自动轮播，空闲时恢复
                if (state == ViewPager2.SCROLL_STATE_DRAGGING) {
                    stopAutoScroll();
                } else if (state == ViewPager2.SCROLL_STATE_IDLE) {
                    startAutoScroll();
                }
            }
        });

        startAutoScroll();
    }

    private void setupIndicators(int count) {
        indicatorContainer.removeAllViews();
        for (int i = 0; i < count; i++) {
            ImageView dot = new ImageView(getContext());
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.setMargins(4, 0, 4, 0);
            dot.setLayoutParams(params);
            dot.setImageResource(i == 0 ?
                    R.drawable.indicator_dot_selected : R.drawable.indicator_dot_normal);
            indicatorContainer.addView(dot);
        }
    }

    private void updateIndicators(int selectedPosition) {
        for (int i = 0; i < indicatorContainer.getChildCount(); i++) {
            ImageView dot = (ImageView) indicatorContainer.getChildAt(i);
            dot.setImageResource(i == selectedPosition ?
                    R.drawable.indicator_dot_selected : R.drawable.indicator_dot_normal);
        }
    }

    private void startAutoScroll() {
        stopAutoScroll();
        autoScrollRunnable = () -> {
            if (bannerViewPager != null && bannerAdapter.getRealItemCount() > 0) {
                int next = bannerViewPager.getCurrentItem() + 1;
                bannerViewPager.setCurrentItem(next, true);
            }
            autoScrollHandler.postDelayed(autoScrollRunnable, BANNER_DELAY);
        };
        autoScrollHandler.postDelayed(autoScrollRunnable, BANNER_DELAY);
    }

    private void stopAutoScroll() {
        if (autoScrollRunnable != null) {
            autoScrollHandler.removeCallbacks(autoScrollRunnable);
        }
    }

    /**
     * 从网络加载轮播图数据
     */
    private void loadBannerData() {
        HttpHelper.get(ApiConfig.bannerListUrl(getContext()), new HttpHelper.Callback() {
            @Override
            public void onSuccess(String response) {
                if (getView() == null) return;
                try {
                    JSONObject json = new JSONObject(response);
                    if (json.getInt("code") == 0) {
                        JSONArray dataArray = json.getJSONArray("data");
                        List<BannerItem> bannerItems = new ArrayList<>();
                        for (int i = 0; i < dataArray.length(); i++) {
                            JSONObject obj = dataArray.getJSONObject(i);
                            BannerItem item = new BannerItem();
                            item.setImageUrl(obj.optString("imageUrl", ""));
                            item.setLinkUrl(obj.optString("linkUrl", ""));
                            item.setTitle(obj.optString("title", ""));
                            bannerItems.add(item);
                        }

                        if (!bannerItems.isEmpty()) {
                            bannerAdapter.setItems(bannerItems);
                            int startPos = bannerItems.size() * 500;
                            bannerViewPager.setCurrentItem(startPos, false);
                            setupIndicators(bannerItems.size());

                            // 加载网络图片
                            for (int i = 0; i < bannerItems.size(); i++) {
                                final int index = i;
                                BannerItem item = bannerItems.get(i);
                                if (item.getImageUrl() != null && !item.getImageUrl().isEmpty()) {
                                    HttpHelper.downloadBitmap(item.getImageUrl(),
                                            new HttpHelper.BitmapCallback() {
                                                @Override
                                                public void onSuccess(Bitmap bitmap) {
                                                    bannerAdapter.setBitmapForPosition(index, bitmap);
                                                }

                                                @Override
                                                public void onError(String error) {
                                                    Log.w(TAG, "Banner image load failed: " + error);
                                                }
                                            });
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Parse banner data error: " + e.getMessage());
                    // 解析失败使用本地默认图片，不做额外处理
                }
            }

            @Override
            public void onError(String error) {
                Log.w(TAG, "Load banner error: " + error);
                // 网络失败，继续使用本地默认轮播图
            }
        });
    }

    // ================================================================
    //                       教程版块
    // ================================================================

    private void setupTutorials() {
        List<TutorialItem> tutorials = new ArrayList<>();

        tutorials.add(new TutorialItem(
                R.drawable.bp_bookopen,
                "GG 使用教程",
                "学习GG修改器的基本使用方法",
                "ACTION_TUTORIAL_GG"
        ));

        tutorials.add(new TutorialItem(
                R.drawable.bp_filecode,
                "C++ 模块编写教程",
                "从入口到内存读写与悬浮窗控件对接",
                "ACTION_TUTORIAL_CPP"
        ));

        tutorials.add(new TutorialItem(
                R.drawable.bp_braces,
                "函数文档",
                "GG修改器Lua API完整参考文档",
                "ACTION_TUTORIAL_LUA_DOC"
        ));

        tutorials.add(new TutorialItem(
                R.drawable.bp_lock,
                "加密教程",
                "保护你的Lua脚本代码安全",
                "ACTION_TUTORIAL_ENCRYPT"
        ));

        tutorials.add(new TutorialItem(
                R.drawable.bp_puzzle,
                "函数添加",
                "学习如何自定义扩展修改器功能",
                "ACTION_TUTORIAL_FUNCTION"
        ));

        TutorialAdapter adapter = new TutorialAdapter(tutorials, (item, position) -> {
            switch (item.getActionKey()) {
                case "ACTION_TUTORIAL_GG":
                    Intent intent = new Intent(getContext(), GGTutorialActivity.class);
                    startActivity(intent);
                    break;

                case "ACTION_TUTORIAL_CPP":
                    startActivity(new Intent(getContext(), CppTutorialActivity.class));
                    break;

                case "ACTION_TUTORIAL_LUA_DOC":
                    Intent intent2 = new Intent(getContext(), GGFunctionDocumentViewActivity.class);
                    startActivity(intent2);
                    break;

                case "ACTION_TUTORIAL_ENCRYPT":
                    Intent intent3 = new Intent(getContext(), EncryptTutorialActivity.class);
                    startActivity(intent3);
                    break;

                case "ACTION_TUTORIAL_FUNCTION":
                    Intent intent6 = new Intent(getContext(), GGFunctionAddingTutorialActivity.class);
                    startActivity(intent6);
                    break;

                default:
                    Toast.makeText(getContext(), "打开失败："+item.getTitle(), Toast.LENGTH_SHORT).show();
                    break;
            }
        });

        tutorialRecyclerView.setLayoutManager(new androidx.recyclerview.widget.GridLayoutManager(requireContext(), 2));
        tutorialRecyclerView.setAdapter(adapter);
        tutorialRecyclerView.setNestedScrollingEnabled(false);
    }

    // ================================================================
    //                       脚本分享版块
    // ================================================================

    private void setupScripts() {
        scriptAdapter = new ScriptAdapter((item, position) -> {
            // TODO: 点击脚本分享项
            if (item.getUrl() != null && !item.getUrl().isEmpty()) {
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(item.getUrl()));
                    startActivity(intent);
                } catch (Exception e) {
                    Toast.makeText(getContext(), "无法打开链接", Toast.LENGTH_SHORT).show();
                }
            } else {
                Toast.makeText(getContext(), item.getTitle(), Toast.LENGTH_SHORT).show();
            }
        });

        scriptRecyclerView.setLayoutManager(new LinearLayoutManager(getContext()));
        scriptRecyclerView.setAdapter(scriptAdapter);
        scriptRecyclerView.setNestedScrollingEnabled(false);
    }

    private void loadScriptData() {
        scriptLoading.setVisibility(View.VISIBLE);
        scriptEmpty.setVisibility(View.GONE);
        scriptRecyclerView.setVisibility(View.GONE);

        HttpHelper.get(ApiConfig.scriptListUrl(getContext()), new HttpHelper.Callback() {
            @Override
            public void onSuccess(String response) {
                if (getView() == null) return;
                scriptLoading.setVisibility(View.GONE);
                try {
                    JSONObject json = new JSONObject(response);
                    if (json.getInt("code") == 0) {
                        JSONArray dataArray = json.getJSONArray("data");
                        List<ScriptItem> scripts = new ArrayList<>();
                        for (int i = 0; i < dataArray.length(); i++) {
                            JSONObject obj = dataArray.getJSONObject(i);
                            ScriptItem item = new ScriptItem();
                            item.setId(obj.optInt("id", 0));
                            item.setTitle(obj.optString("title", ""));
                            item.setDesc(obj.optString("desc", ""));
                            item.setAuthor(obj.optString("author", ""));
                            item.setTag(obj.optString("tag", ""));
                            item.setDate(obj.optString("date", ""));
                            item.setUrl(obj.optString("url", ""));
                            scripts.add(item);
                        }

                        if (scripts.isEmpty()) {
                            scriptEmpty.setVisibility(View.VISIBLE);
                        } else {
                            scriptRecyclerView.setVisibility(View.VISIBLE);
                            scriptAdapter.setItems(scripts);
                        }
                    } else {
                        scriptEmpty.setVisibility(View.VISIBLE);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Parse script data error", e);
                    scriptEmpty.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onError(String error) {
                if (getView() == null) return;
                showOffline();
                scriptLoading.setVisibility(View.GONE);
                scriptEmpty.setVisibility(View.VISIBLE);
                Log.w(TAG, "Load script error: " + error);
            }
        });
    }

    // ================================================================
//                       资源获取版块
// ================================================================

    /**
     * 获取内置资源列表
     * ====== 在这里配置你的内置资源 ======
     */
    private List<ResourceItem> getBuiltInResources() {
        List<ResourceItem> list = new ArrayList<>();

        list.add(ResourceItem.createBuiltIn(
                -1,                                         // id（负数表示内置）
                "GG修改器 官方下载",                       // 标题
                "强大的安卓游戏修改工具",                      // 描述
                "v101.1",                                    // 版本
                "GameGuardian Team",                          // 作者
                "39.45 MB",                                     // 大小
                "工具",                                       // 分类
                "resources/gameguardian.md",                   // assets中md路径
                " ",                 // assets中图标路径（可选）
                "https://gameguardian.net/download"             // 下载链接
        ));


        // ====== 可继续添加更多内置资源 ======

        return list;
    }

    private void setupResources() {
        resourceAdapter = new ResourceAdapter(new ResourceAdapter.OnResourceClickListener() {
            @Override
            public void onDownloadClick(ResourceItem item, int position) {
                // 点击"获取"按钮 → 直接跳转下载
                if (item.getDownloadUrl() != null && !item.getDownloadUrl().isEmpty()) {
                    try {
                        Intent intent = new Intent(Intent.ACTION_VIEW,
                                Uri.parse(item.getDownloadUrl()));
                        startActivity(intent);
                    } catch (Exception e) {
                        Toast.makeText(getContext(), "无法打开下载链接", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    // 没有直接下载链接，打开详情页
                    openResourceDetail(item);
                }
            }

            @Override
            public void onItemClick(ResourceItem item, int position) {
                // 点击资源项 → 打开详情页
                openResourceDetail(item);
            }
        });

        resourceRecyclerView.setLayoutManager(new LinearLayoutManager(getContext()));
        resourceRecyclerView.setAdapter(resourceAdapter);
        resourceRecyclerView.setNestedScrollingEnabled(false);
    }

    /**
     * 打开资源详情页
     */
    private void openResourceDetail(ResourceItem item) {
        Intent intent = new Intent(getContext(), ResourceDetailActivity.class);
        intent.putExtra(ResourceDetailActivity.EXTRA_RESOURCE_ITEM, item);
        startActivity(intent);
    }

    private void loadResourceData() {
        resourceLoading.setVisibility(View.VISIBLE);
        resourceEmpty.setVisibility(View.GONE);
        resourceRecyclerView.setVisibility(View.GONE);

        // 1. 先加载内置资源
        List<ResourceItem> builtInList = getBuiltInResources();

        // 2. 再请求网络资源
        HttpHelper.get(ApiConfig.resourceListUrl(getContext()), new HttpHelper.Callback() {
            @Override
            public void onSuccess(String response) {
                if (getView() == null) return;
                resourceLoading.setVisibility(View.GONE);
                resourceRecyclerView.setVisibility(View.VISIBLE);

                List<ResourceItem> allResources = new ArrayList<>(builtInList);

                try {
                    JSONObject json = new JSONObject(response);
                    if (json.getInt("code") == 0) {
                        JSONArray dataArray = json.getJSONArray("data");
                        for (int i = 0; i < dataArray.length(); i++) {
                            JSONObject obj = dataArray.getJSONObject(i);
                            ResourceItem item = new ResourceItem();
                            item.setId(obj.optInt("id", 0));
                            item.setTitle(obj.optString("title", ""));
                            item.setDesc(obj.optString("desc", ""));
                            item.setIconUrl(obj.optString("iconUrl", ""));
                            item.setSize(obj.optString("size", ""));
                            item.setDownloadUrl(obj.optString("downloadUrl", ""));
                            item.setVersion(obj.optString("version", ""));
                            item.setAuthor(obj.optString("author", ""));
                            item.setUpdateDate(obj.optString("updateDate", ""));
                            item.setCategory(obj.optString("category", ""));
                            item.setDetailUrl(obj.optString("detailUrl", ""));
                            item.setDownloadCount(obj.optInt("downloadCount", 0));
                            item.setRating((float) obj.optDouble("rating", 0));
                            item.setBuiltIn(false);
                            allResources.add(item);
                        }
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Parse resource data error", e);
                }

                if (allResources.isEmpty()) {
                    resourceEmpty.setVisibility(View.VISIBLE);
                    resourceRecyclerView.setVisibility(View.GONE);
                } else {
                    resourceAdapter.setItems(allResources);
                }
            }

            @Override
            public void onError(String error) {
                if (getView() == null) return;
                showOffline();
                resourceLoading.setVisibility(View.GONE);
                Log.w(TAG, "Load resource error: " + error);

                // 网络失败，仍然显示内置资源
                if (builtInList.isEmpty()) {
                    resourceEmpty.setVisibility(View.VISIBLE);
                } else {
                    resourceRecyclerView.setVisibility(View.VISIBLE);
                    resourceAdapter.setItems(builtInList);
                }
            }
        });
    }

    // ================================================================
    //                       生命周期
    // ================================================================

    @Override
    public void onResume() {
        super.onResume();
        startAutoScroll();
    }

    @Override
    public void onPause() {
        super.onPause();
        stopAutoScroll();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        stopAutoScroll();
        autoScrollHandler.removeCallbacksAndMessages(null);
    }
}
