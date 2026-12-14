package cn.helpolder.family;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Icon;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONException;

final class FamilyContact {
    final FamilyContactKey key;
    final String name, target, photo;
    final CallMode mode;

    FamilyContact(FamilyContactKey key, String name, CallMode mode, String target, String photo) {
        this.key = key;
        this.name = name;
        this.mode = mode;
        this.target = target;
        this.photo = photo;
    }

    static SharedPreferences store(Context context) {
        return context.getSharedPreferences("family_contacts", Context.MODE_PRIVATE);
    }

    static FamilyContact load(Context context, String id) {
        if (id == null || id.length() != 36) return null;
        String raw = store(context).getString(id, null);
        if (raw == null) return null;
        try {
            JSONArray row = new JSONArray(raw);
            // Four-field contacts predate video shortcuts.
            CallMode mode = CallMode.fromFlags(row.getBoolean(1), row.length() > 4 && row.getBoolean(4));
            FamilyContactKey key = new FamilyContactKey(id, row.length() > 5 ? row.getString(5) : null);
            return new FamilyContact(key, row.getString(0), mode, row.getString(2), row.getString(3));
        } catch (JSONException e) {
            return null;
        }
    }

    void save(Context context, FamilyContact previous) {
        JSONArray row = new JSONArray().put(name).put(mode.wechat()).put(target).put(photo)
                .put(mode == CallMode.VIDEO).put(key.shortcutId);
        // Revoke the old intent and publish the new contact in the same preference edit.
        SharedPreferences.Editor edit = store(context).edit();
        if (previous != null) edit.remove(previous.key.token);
        edit.putString(key.token, row.toString()).apply();
    }

    String method() { return mode.label; }

    Bitmap avatar() { return avatar(name, photo); }

    static Bitmap avatar(String name, String photo) {
        if (!photo.isEmpty()) {
            byte[] data = Base64.decode(photo, Base64.DEFAULT);
            Bitmap image = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (image != null) return image;
        }
        Bitmap image = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(Color.rgb(23, 97, 88));
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(76);
        canvas.drawText(name.substring(0, name.offsetByCodePoints(0, 1)), 72,
                72 - (paint.ascent() + paint.descent()) / 2, paint);
        return image;
    }

    ShortcutInfo shortcut(Context context) {
        Intent launch = new Intent(context, FamilyShortcutActivity.class)
                .setAction(FamilyShortcutActivity.OPEN).putExtra("token", key.token)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        return new ShortcutInfo.Builder(context, key.shortcutId).setShortLabel(name)
                .setLongLabel(name + " · " + method()).setIcon(Icon.createWithBitmap(avatar())).setIntent(launch).build();
    }
}
