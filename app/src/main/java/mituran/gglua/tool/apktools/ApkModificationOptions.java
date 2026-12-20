package mituran.gglua.tool.apktools;

import java.util.List;

/**
 * Data required to modify an APK.
 *
 * <p>This model is kept independent from the Activity so the APK processing
 * pipeline and preset persistence can use it without depending on UI code.</p>
 */
public class ApkModificationOptions {

    public List<GgFunctionAdder.FunctionEntry> functionEntries;
    public String apkPath;

    public String newAppName;
    public String newPackageName;
    public String newVersionName;
    public String newIconPath;

    public boolean deleteEntry;
    public boolean keepHwAccel;
    public boolean keepSwAccel;
    public String hwActivityName;
    public String swActivityName;

    public boolean embedScript;
    public String scriptPath;

    public boolean slimApk;
    public boolean slimArsc;
    public boolean slimRes;
    public boolean slimDex;

    public boolean addFunctions;
    public List<String> selectedFunctionNames;

    public boolean uiBeautify;

    @Override
    public String toString() {
        return "ApkModificationOptions{" +
                "apkPath='" + apkPath + '\'' +
                ", newAppName='" + newAppName + '\'' +
                ", newPackageName='" + newPackageName + '\'' +
                ", newVersionName='" + newVersionName + '\'' +
                ", newIconPath='" + newIconPath + '\'' +
                ", deleteEntry=" + deleteEntry +
                ", embedScript=" + embedScript +
                ", slimApk=" + slimApk +
                ", addFunctions=" + addFunctions +
                ", selectedFunctions=" + (selectedFunctionNames != null ? selectedFunctionNames.size() : 0) +
                ", uiBeautify=" + uiBeautify +
                '}';
    }
}
