package com.magpie.android;

import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

final class OriginActionRow {
    static LinearLayout create(Ui ui, String label, Runnable action) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(14), ui.dp(13), ui.dp(14), ui.dp(13));
        row.setBackground(ui.round(ui.col(M3.SURFACE_CONTAINER_HIGH), 14f));
        TextView t = ui.text(label, 14f, M3.ON_SURFACE, true);
        row.addView(t, ui.weight(1));
        row.addView(ui.text("›", 20f, M3.ON_SURFACE_VARIANT, false));
        row.setOnClickListener(v -> action.run());
        return row;
    }
}
