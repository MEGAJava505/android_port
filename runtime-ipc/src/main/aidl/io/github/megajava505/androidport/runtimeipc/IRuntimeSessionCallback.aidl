package io.github.megajava505.androidport.runtimeipc;

import android.os.Bundle;

oneway interface IRuntimeSessionCallback {
    void onStateChanged(in Bundle snapshot);
    void onDiagnostic(in Bundle diagnostic);
    void onSaveLocationsChanged(in Bundle saveLocations);
}
