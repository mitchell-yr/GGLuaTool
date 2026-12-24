package com.ggtool.clang.plugin.api;

import com.ggtool.clang.plugin.api.CompileResult;

oneway interface ICompileCallback {
    void onProgress(int stage, int percent, String detail);
    void onFinished(in CompileResult result);
}
