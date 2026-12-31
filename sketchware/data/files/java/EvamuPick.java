package com.my.dial;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.os.Bundle;

/** Opens the system picker and hands back one photo, scaled down. */
public class EvamuPick extends Activity {
    interface Got { void got(Bitmap b); }
    static Got waiting;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b == null) startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 1);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        Bitmap out = null;
        if (result == RESULT_OK && data != null && data.getData() != null) try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(getContentResolver().openInputStream(data.getData()), null, o);
            o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / 720);
            o.inJustDecodeBounds = false;
            out = BitmapFactory.decodeStream(getContentResolver().openInputStream(data.getData()), null, o);
        } catch (Exception unreadable) { }
        if (out != null && waiting != null) waiting.got(out);
        waiting = null;
        finish();
    }
}
