package mituran.gglua.tool.plugin;

//  插件管理器

import android.content.Context;
import mituran.gglua.tool.model.Plugin;
import org.json.JSONObject;
import java.io.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class PluginManager {
    private static final String PLUGINS_DIR = "/sdcard/GGtool/plugins/";
    private static final String PLUGIN_INFO_FILE = "plugin_info.json";
    private static final String PLUGIN_DOC_FILE = "document.md";
    private static final long MAX_PLUGIN_ARCHIVE_BYTES = 128L * 1024 * 1024;
    private static final long MAX_PLUGIN_UNPACKED_BYTES = 512L * 1024 * 1024;
    private static final int MAX_PLUGIN_ARCHIVE_ENTRIES = 4096;

    private Context context;

    public PluginManager(Context context) {
        this.context = context;
        ensurePluginsDirectory();
    }

    private void ensurePluginsDirectory() {
        File dir = new File(PLUGINS_DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
    }

    // 获取所有插件
    public List<Plugin> getAllPlugins() {
        List<Plugin> plugins = new ArrayList<>();
        File pluginsDir = new File(PLUGINS_DIR);

        if (pluginsDir.exists() && pluginsDir.isDirectory()) {
            File[] folders = pluginsDir.listFiles(File::isDirectory);
            if (folders != null) {
                for (File folder : folders) {
                    try {
                        Plugin plugin = loadPlugin(folder);
                        if (plugin != null) {
                            plugins.add(plugin);
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }
        }

        return plugins;
    }

    // 加载单个插件
    private Plugin loadPlugin(File folder) throws Exception {
        File infoFile = new File(folder, PLUGIN_INFO_FILE);
        if (!infoFile.exists()) {
            return null;
        }

        String jsonContent = readFile(infoFile);
        JSONObject json = new JSONObject(jsonContent);
        return Plugin.fromJson(folder.getName(), folder.getAbsolutePath(), json);
    }

    // 保存插件配置
    public boolean savePluginInfo(Plugin plugin) {
        try {
            File infoFile = new File(plugin.getFolderPath(), PLUGIN_INFO_FILE);
            JSONObject json = plugin.toJson();
            writeFile(infoFile, json.toString(2));
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    // 删除插件
    public boolean deletePlugin(Plugin plugin) {
        File folder = new File(plugin.getFolderPath());
        return deleteRecursive(folder);
    }

    private boolean deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] files = file.listFiles();
            if (files != null) {
                for (File child : files) {
                    deleteRecursive(child);
                }
            }
        }
        return file.delete();
    }

    // 导出插件为zip
    public boolean exportPlugin(Plugin plugin, String exportPath) {
        try {
            File sourceFolder = new File(plugin.getFolderPath());
            File zipFile = new File(exportPath, plugin.getName() + ".zip");

            FileOutputStream fos = new FileOutputStream(zipFile);
            ZipOutputStream zos = new ZipOutputStream(fos);

            zipFolder(sourceFolder, sourceFolder.getName(), zos);

            zos.close();
            fos.close();
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    private void zipFolder(File folder, String parentFolder, ZipOutputStream zos) throws IOException {
        File[] files = folder.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    zipFolder(file, parentFolder + "/" + file.getName(), zos);
                } else {
                    FileInputStream fis = new FileInputStream(file);
                    ZipEntry zipEntry = new ZipEntry(parentFolder + "/" + file.getName());
                    zos.putNextEntry(zipEntry);

                    byte[] buffer = new byte[1024];
                    int length;
                    while ((length = fis.read(buffer)) > 0) {
                        zos.write(buffer, 0, length);
                    }

                    fis.close();
                    zos.closeEntry();
                }
            }
        }
    }

    // 导入插件
    public boolean importPlugin(String zipPath) {
        File pluginsDir = new File(PLUGINS_DIR).getAbsoluteFile();
        File stagingDir = null;
        File previousDir = null;
        File finalDir = null;
        boolean oldMoved = false;
        try {
            File zipFile = new File(zipPath);
            if (!zipFile.isFile()) throw new IOException("插件压缩包不存在");
            if (zipFile.length() > MAX_PLUGIN_ARCHIVE_BYTES) {
                throw new IOException("插件压缩包超过允许大小");
            }
            if (!pluginsDir.exists() && !pluginsDir.mkdirs() && !pluginsDir.isDirectory()) {
                throw new IOException("无法创建插件目录");
            }
            stagingDir = java.nio.file.Files.createTempDirectory(
                    pluginsDir.toPath(), ".plugin-import-").toFile();

            String pluginName = null;
            int entryCount = 0;
            long unpackedBytes = 0;
            Set<String> seenEntries = new HashSet<>();
            try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
                ZipEntry entry;
                byte[] buffer = new byte[16 * 1024];
                while ((entry = zis.getNextEntry()) != null) {
                    entryCount++;
                    if (entryCount > MAX_PLUGIN_ARCHIVE_ENTRIES) {
                        throw new IOException("插件文件数量过多");
                    }
                    String entryName = entry.getName();
                    if (entryName == null || entryName.isEmpty() || entryName.startsWith("/")
                            || entryName.length() > 4096 || entryName.indexOf('\\') >= 0
                            || entryName.indexOf('\0') >= 0) {
                        throw new IOException("插件压缩包包含无效路径");
                    }
                    String[] parts = entryName.split("/", -1);
                    String rootName = parts[0];
                    if (rootName.isEmpty() || ".".equals(rootName) || "..".equals(rootName)) {
                        throw new IOException("插件压缩包根目录无效");
                    }
                    if (pluginName == null) pluginName = rootName;
                    else if (!pluginName.equals(rootName)) {
                        throw new IOException("插件压缩包必须只包含一个插件目录");
                    }
                    if (parts.length == 1 && !entry.isDirectory()) {
                        throw new IOException("插件文件必须位于插件目录中");
                    }

                    File outputFile = stagingDir;
                    for (int i = 1; i < parts.length; i++) {
                        if (parts[i].isEmpty()) continue;
                        if (".".equals(parts[i]) || "..".equals(parts[i])) {
                            throw new IOException("插件压缩包包含目录穿越路径");
                        }
                        outputFile = new File(outputFile, parts[i]);
                    }
                    String stagingPath = stagingDir.getCanonicalPath();
                    String outputPath = outputFile.getCanonicalPath();
                    if (!outputPath.equals(stagingPath)
                            && !outputPath.startsWith(stagingPath + File.separator)) {
                        throw new IOException("插件路径超出暂存目录");
                    }
                    if (!seenEntries.add(outputPath)) {
                        throw new IOException("插件压缩包包含重复路径");
                    }

                    if (entry.isDirectory()) {
                        if (!outputFile.exists() && !outputFile.mkdirs()) {
                            throw new IOException("无法创建插件目录");
                        }
                    } else {
                        File parent = outputFile.getParentFile();
                        if (parent != null && !parent.exists() && !parent.mkdirs()) {
                            throw new IOException("无法创建插件文件目录");
                        }
                        try (FileOutputStream output = new FileOutputStream(outputFile)) {
                            int length;
                            while ((length = zis.read(buffer)) != -1) {
                                if (unpackedBytes > MAX_PLUGIN_UNPACKED_BYTES - length) {
                                    throw new IOException("插件解压后超过允许大小");
                                }
                                output.write(buffer, 0, length);
                                unpackedBytes += length;
                            }
                            output.flush();
                            output.getFD().sync();
                        }
                    }
                    zis.closeEntry();
                }
            }

            if (pluginName == null) throw new IOException("插件压缩包为空");
            File infoFile = new File(stagingDir, PLUGIN_INFO_FILE);
            if (!infoFile.isFile()) throw new IOException("插件缺少 plugin_info.json");
            JSONObject metadata = new JSONObject(readFile(infoFile));
            if (Plugin.fromJson(pluginName, stagingDir.getAbsolutePath(), metadata) == null) {
                throw new IOException("插件信息无法读取");
            }

            finalDir = new File(pluginsDir, pluginName);
            if (finalDir.exists()) {
                previousDir = new File(pluginsDir,
                        ".plugin-old-" + java.util.UUID.randomUUID());
                moveDirectoryAtomically(finalDir, previousDir);
                oldMoved = true;
            }
            moveDirectoryAtomically(stagingDir, finalDir);
            stagingDir = null;

            if (oldMoved) {
                deleteRecursive(previousDir);
                previousDir = null;
            }
            return true;

        } catch (Exception e) {
            e.printStackTrace();
            if (oldMoved && previousDir != null && previousDir.exists()
                    && finalDir != null && !finalDir.exists()) {
                try {
                    moveDirectoryAtomically(previousDir, finalDir);
                    previousDir = null;
                } catch (IOException restoreError) {
                    e.addSuppressed(restoreError);
                }
            }
            return false;
        } finally {
            if (stagingDir != null && stagingDir.exists()) deleteRecursive(stagingDir);
        }
    }

    private void moveDirectoryAtomically(File source, File target) throws IOException {
        try {
            java.nio.file.Files.move(source.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException error) {
            throw new IOException("存储不支持安全替换，现有插件保持不变", error);
        }
    }

    // 读取文档
    public String readPluginDocument(Plugin plugin) {
        try {
            File docFile = new File(plugin.getFolderPath(), PLUGIN_DOC_FILE);
            if (docFile.exists()) {
                return readFile(docFile);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return "文档不存在";
    }

    private String readFile(File file) throws IOException {
        BufferedReader reader = new BufferedReader(new FileReader(file));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line).append("\n");
        }
        reader.close();
        return sb.toString();
    }

    private void writeFile(File file, String content) throws IOException {
        mituran.gglua.tool.storage.SafeFileWriter.writeAtomic(file,
                content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
