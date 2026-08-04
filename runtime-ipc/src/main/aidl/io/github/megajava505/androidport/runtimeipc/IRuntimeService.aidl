package io.github.megajava505.androidport.runtimeipc;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import io.github.megajava505.androidport.runtimeipc.IRuntimeSessionCallback;

interface IRuntimeService {
    int getProtocolVersion();
    Bundle getRuntimeDescriptor();
    Bundle probe(in Bundle request);
    String createSession(in Bundle launchRequest, IRuntimeSessionCallback callback);
    oneway void requestPrepare(String sessionId);
    oneway void requestLaunch(String sessionId);
    oneway void requestPause(String sessionId);
    oneway void requestResume(String sessionId);
    oneway void requestStop(String sessionId);
    Bundle getSessionSnapshot(String sessionId);
    Bundle getSaveLocations(String sessionId);
    ParcelFileDescriptor openDiagnostics(String sessionId);
    void destroySession(String sessionId);
}
