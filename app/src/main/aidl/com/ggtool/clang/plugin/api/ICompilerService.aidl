package com.ggtool.clang.plugin.api;

import android.os.ParcelFileDescriptor;
import com.ggtool.clang.plugin.api.CompileResult;
import com.ggtool.clang.plugin.api.ICompileCallback;

interface ICompilerService {
    int getProtocolVersion();
    String getToolchainVersion();
    String[] getCapabilities();

    oneway void compile(
            String requestId,
            in ParcelFileDescriptor sourceFd,
            in ParcelFileDescriptor outputSoFd,
            in ParcelFileDescriptor outputLogFd,
            int optimizationLevel,
            int timeoutMs,
            boolean verbose,
            in ICompileCallback callback);

    oneway void cancel(String requestId);

    // Append after cancel to keep the v1 transaction codes stable.
    oneway void compileProject(
            String requestId,
            in ParcelFileDescriptor projectZipFd,
            in ParcelFileDescriptor outputSoFd,
            in ParcelFileDescriptor outputLogFd,
            int optimizationLevel,
            int timeoutMs,
            boolean verbose,
            in ICompileCallback callback);
}
