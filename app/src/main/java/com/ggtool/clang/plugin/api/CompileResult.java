package com.ggtool.clang.plugin.api;

import android.os.Parcel;
import android.os.Parcelable;

/** Small result metadata returned over Binder; the .so and full log travel on PFDs. */
public final class CompileResult implements Parcelable {
    public final int status;
    public final String requestId;
    public final String message;
    public final String sha256;
    public final long artifactBytes;
    public final long sourceBytes;
    public final long compileMs;
    public final long linkMs;
    public final long totalMs;

    public CompileResult(int status, String requestId, String message, String sha256,
                         long artifactBytes, long sourceBytes, long compileMs,
                         long linkMs, long totalMs) {
        this.status = status;
        this.requestId = requestId;
        this.message = message;
        this.sha256 = sha256;
        this.artifactBytes = artifactBytes;
        this.sourceBytes = sourceBytes;
        this.compileMs = compileMs;
        this.linkMs = linkMs;
        this.totalMs = totalMs;
    }

    public boolean isOk() { return status == CompilerApi.STATUS_OK; }

    private CompileResult(Parcel in) {
        status = in.readInt();
        requestId = in.readString();
        message = in.readString();
        sha256 = in.readString();
        artifactBytes = in.readLong();
        sourceBytes = in.readLong();
        compileMs = in.readLong();
        linkMs = in.readLong();
        totalMs = in.readLong();
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeInt(status);
        dest.writeString(requestId);
        dest.writeString(message);
        dest.writeString(sha256);
        dest.writeLong(artifactBytes);
        dest.writeLong(sourceBytes);
        dest.writeLong(compileMs);
        dest.writeLong(linkMs);
        dest.writeLong(totalMs);
    }

    @Override
    public int describeContents() { return 0; }

    public static final Creator<CompileResult> CREATOR = new Creator<CompileResult>() {
        @Override public CompileResult createFromParcel(Parcel in) { return new CompileResult(in); }
        @Override public CompileResult[] newArray(int size) { return new CompileResult[size]; }
    };

    @Override
    public String toString() {
        return "CompileResult{status=" + status + "(" + CompilerApi.statusName(status)
                + "), id=" + requestId + ", message=" + message + ", sha256=" + sha256
                + ", artifactBytes=" + artifactBytes + ", sourceBytes=" + sourceBytes
                + ", compileMs=" + compileMs + ", linkMs=" + linkMs + ", totalMs=" + totalMs + "}";
    }
}
