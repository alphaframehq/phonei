package com.phonei.app;

import android.app.AlertDialog;
import android.os.Build;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** On-device preview. Excerpts only become editable analysis drafts. */
final class ResearchPreview {
    private static final int USE_SELECTION = Menu.FIRST + 48;

    static void show(MainActivity activity, ResearchPage page) {
        LinearLayout content = activity.vertical();
        content.setPadding(activity.dp(20), activity.dp(4), activity.dp(20), activity.dp(16));

        String host = ResearchPage.sourceHost(page.sourceUrl);
        if (!page.title.isEmpty()) {
            TextView title = activity.txt(page.title, 18, activity.fg);
            if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
            content.addView(title);
            activity.gap(content, 5);
        }
        TextView source = activity.txt(page.sourceUrl, 13, activity.muted);
        source.setTextDirection(View.TEXT_DIRECTION_LTR);
        source.setTextIsSelectable(true);
        content.addView(source);
        activity.gap(content, 12);
        activity.label(content, activity.tr("Long-press the page text to select an excerpt for analysis.",
            "विश्लेषण के लिए पेज का हिस्सा चुनने हेतु टेक्स्ट दबाकर रखें।"), 13, activity.muted);
        if (page.previewClipped) {
            activity.label(content, activity.tr("Preview shows the first 12,000 characters.",
                "पूर्वावलोकन में पहले 12,000 अक्षर दिख रहे हैं।"), 13, activity.muted);
        }
        activity.gap(content, 12);

        TextView body = activity.txt(page.text, 16, activity.fg);
        body.setTextIsSelectable(true);
        content.addView(body);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);

        String useText = page.text.length() <= ResearchPage.EXCERPT_LIMIT
            ? activity.tr("Use page text", "पेज का टेक्स्ट लें")
            : activity.tr("Use first 2,000", "पहले 2,000 अक्षर लें");
        AlertDialog preview = activity.dialogBuilder().setTitle(host).setView(scroll)
            .setNegativeButton(activity.tr("Close", "बंद करें"), null)
            .setNeutralButton(activity.tr("Open source", "स्रोत खोलें"), (dialog, which)->activity.reviewResearchSource(page.sourceUrl))
            .setPositiveButton(useText, (dialog, which)->activity.prepareResearchDraft(page.openingExcerpt(), page.sourceUrl))
            .create();
        body.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                menu.add(Menu.NONE, USE_SELECTION, 0, activity.tr("Use selected text", "चुना टेक्स्ट इस्तेमाल करें"))
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                return false;
            }
            @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                if (item.getItemId() != USE_SELECTION) return false;
                String excerpt = page.selectedExcerpt(body.getSelectionStart(), body.getSelectionEnd());
                if (excerpt.isEmpty()) {
                    Toast.makeText(activity, activity.tr("Select 1 to 2,000 characters of page text.",
                        "पेज टेक्स्ट के 1 से 2,000 अक्षर चुनें।"), Toast.LENGTH_SHORT).show();
                    return true;
                }
                if (!preview.isShowing()) return true;
                mode.finish();
                preview.dismiss();
                activity.prepareResearchDraft(excerpt, page.sourceUrl);
                return true;
            }
            @Override public void onDestroyActionMode(ActionMode mode) {}
        });
        activity.activeDialog = preview;
        preview.show();
    }

    private ResearchPreview() {}
}
