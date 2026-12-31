package com.my.dial;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;
import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.ApiException;

/** Invisible: shows Google's account picker, hands the token to Firebase, closes. */
public class GoogleSignActivity extends Activity {
    private static final String WEB_CLIENT = "605415295992-njuv5bij426v97cri7uhnddvpdjiq04h.apps.googleusercontent.com";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) return;
        GoogleSignInOptions o = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(WEB_CLIENT).requestEmail().build();
        startActivityForResult(GoogleSignIn.getClient(this, o).getSignInIntent(), 7);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 7) return;
        try {
            final GoogleSignInAccount a = GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException.class);
            EvamuCloud.async(new EvamuCloud.Job() {
                @Override public Object run() throws Exception {
                    EvamuCloud.signInGoogle(getApplicationContext(), a.getIdToken(), a.getDisplayName());
                    return null;
                }
            }, new EvamuCloud.Done() {
                @Override public void done(Object r, String error) {
                    if (error != null) Notice.show(getApplicationContext(), error);
                    finish();
                }
            });
        } catch (ApiException e) {
            // 10 means this package and SHA-1 are not registered in Firebase
            Notice.show(this, "Google sign-in failed (" + e.getStatusCode() + ")");
            finish();
        }
    }
}
