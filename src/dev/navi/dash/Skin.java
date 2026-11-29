package dev.navi.dash;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

/** 画面の配色。 */
class Skin {
    final String name;
    final int top, bottom, card, text, sub, accent;

    Skin(String name, String top, String bottom, String card, String text, String sub, String accent) {
        this.name = name;
        this.top = Color.parseColor(top);
        this.bottom = Color.parseColor(bottom);
        this.card = Color.parseColor(card);
        this.text = Color.parseColor(text);
        this.sub = Color.parseColor(sub);
        this.accent = Color.parseColor(accent);
    }

    static final Skin[] ALL = {
        new Skin("宇宙", "#0B1026", "#33235C", "#2EFFFFFF", "#FFFFFF", "#C9C4E6", "#7FE3F5"),
        new Skin("シンプル", "#F4F5F7", "#E3E6EB", "#FFFFFFFF", "#15181D", "#59616E", "#1769D2"),
        new Skin("夜用", "#000000", "#000000", "#FF160B08", "#E0876A", "#9A5B48", "#E0603C"),
    };

    GradientDrawable background() {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {top, bottom});
    }

    GradientDrawable card(float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(card);
        d.setCornerRadius(radius);
        return d;
    }
}
