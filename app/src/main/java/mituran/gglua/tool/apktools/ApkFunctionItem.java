package mituran.gglua.tool.apktools;

/** Immutable identity and display metadata for a selectable APK function. */
public class ApkFunctionItem {
    public String name;
    public String description;
    public boolean isBuiltin;

    public ApkFunctionItem(String name, String description, boolean isBuiltin) {
        this.name = name;
        this.description = description;
        this.isBuiltin = isBuiltin;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof ApkFunctionItem)) return false;
        ApkFunctionItem item = (ApkFunctionItem) other;
        return isBuiltin == item.isBuiltin && name.equals(item.name);
    }

    @Override
    public int hashCode() {
        return name.hashCode() * 31 + (isBuiltin ? 1 : 0);
    }
}
