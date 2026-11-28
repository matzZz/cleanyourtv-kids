package com.gathin.tvhome;

import android.app.Activity;
import android.os.Bundle;

/**
 * The voice search the system starts for a remote's microphone key (VOICE_ASSIST, as the Ugoos UR02 sends it):
 * there is no assistant on this TV, so in kids mode it carries the tiles off and otherwise does nothing.
 */
public class VoiceKeyActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        HomeKeyService.kidsCarryFromVoiceKey();
        finish();
    }
}
