package com.vera.selfpact;

import android.os.Bundle;
import android.content.Intent;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

/** Included only in the explicitly isolated test build, never in normal delivery builds. */
public class ApiAuthorizationProbeActivity extends ComponentActivity {
    public static volatile Integer resultCodeForTest = null;
    private final ActivityResultLauncher<Intent> request = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(),
        result -> resultCodeForTest = result.getResultCode());
    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!getPackageName().startsWith("com.vera.selfpact.apitest"))
            throw new IllegalStateException("Isolated test package required");
    }
    public void requestAccess() {
        resultCodeForTest = null;
        request.launch(TimeBricksApiDataSource.Companion.authorizationIntent());
    }
}
