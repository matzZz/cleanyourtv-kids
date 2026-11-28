package com.gathin.tvhome;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/**
 * tvhome://time links (KidsTime.applyLink), e.g. from a Home Assistant button: change the screen time and finish
 * at once, in a task of its own, so the app the kids are watching stays in front. tvhome://videos fetches kids_playlist's
 * videos now (KidsVideos).
 */
public class KidsTimeLinkActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Uri link = getIntent().getData();
        if (link != null && "surprise".equals(link.getHost())) {
            // name=flyby: the snitch over whatever is in front (an app, an HDMI input), as the person key does there.
            if ("flyby".equals(link.getQueryParameter("name"))) {
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(HomeKeyService::snitchFlyBy, 700);
                finish();
                return;
            }
            // gift5, gift15: just the stars of more screen time (to show them off), on the kids' Home only.
            String name = link.getQueryParameter("name");
            if (name != null && name.matches("gift\\d{1,2}")) {
                if (Kids.on(this)) {
                    MainActivity.askTimeGift(Integer.parseInt(name.substring(4)));
                    startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(getPackageName())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                }
                finish();
                return;
            }
            // Home Assistant's "Kacheln wegangeln": the kids' Home in front (its own task), then the animation.
            if (!MainActivity.askSurprise(link.getQueryParameter("name"))) {
                startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(getPackageName())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
            finish();
            return;
        }
        if (link != null && "videos".equals(link.getHost())) {
            KidsVideos.sync(this, Config.load(this).kidsPlaylist, true);
            finish();
            return;
        }
        Kids.applyPin(this, getIntent().getData());
        Config cfg = Config.load(this);
        if (cfg.kidsTime && !cfg.kidsApps.isEmpty()) {
            KidsTime t = KidsTime.load(this, cfg);
            if (t.applyLink(getIntent().getData(), KidsTime.Moment.of(System.currentTimeMillis()))) {
                t.save(this);
                HomeKeyService.timeChanged();
                // More time: a star per minute on the kids' Home (now, or when they come back to it).
                int add = 0;
                try {
                    add = Integer.parseInt(String.valueOf(link.getQueryParameter("add")).trim());
                } catch (NumberFormatException none) {
                    // not an "add" link
                }
                if (add > 0 && Kids.on(this)) MainActivity.askTimeGift(Math.min(add, 60));   // plays as Home resumes
            }
            // Locking takes effect in kids mode, so a lock while the parents' Home is up switches to it.
            if (t.locked && !Kids.on(this)) {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Kids.SCHEME + "://kids"))
                        .setClass(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        }
        finish();
    }
}
