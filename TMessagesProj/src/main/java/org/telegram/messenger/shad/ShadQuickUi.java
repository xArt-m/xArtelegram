/*
 * xArt Sh — quick-reply template sheets for phone numbers and the composer.
 *
 *  - Long-pressing a message that contains a phone number offers
 *    "Phone quick reply": the selected template is previewed in the
 *    composer (editable) and only sent when the user presses send, through
 *    the owning Shad account via ShadUiBridge.
 *  - Long-pressing the send button in a Shad conversation offers the
 *    general quick messages.
 *  - Long-pressing a template row opens management (edit/duplicate/
 *    reorder/enable/delete); no arbitrary cap on template count.
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.Components.ChatActivityEnterView;

import java.util.List;

/** Bottom-sheet UI for Shad quick-reply templates. */
public final class ShadQuickUi {

    private ShadQuickUi() {
    }

    /** Shows phone-specific templates for the first phone in the message. */
    public static boolean showPhoneTemplates(Activity activity, MessageObject messageObject,
                                             ChatActivityEnterView enterView) {
        if (activity == null || messageObject == null
                || messageObject.messageOwner == null
                || TextUtils.isEmpty(messageObject.messageOwner.message)) {
            return false;
        }
        List<PhoneNumberNormalizer.PhoneMatch> phones =
                PhoneNumberNormalizer.findPhoneNumbers(messageObject.messageOwner.message);
        if (phones.isEmpty()) {
            return false;
        }
        showSheet(activity, 1, phones.get(0).normalized, enterView);
        return true;
    }

    /** Shows general quick messages (composer long-press on send). */
    public static boolean showGeneralTemplates(Context context, ChatActivityEnterView enterView) {
        if (context == null || enterView == null) {
            return false;
        }
        showSheet(context, 0, null, enterView);
        return true;
    }

    private static void showSheet(Context context, int kind, String phoneNormalized,
                                  ChatActivityEnterView enterView) {
        List<ShadModels.QuickTemplate> templates = kind == 1
                ? QuickReplyManager.listPhone(true)
                : QuickReplyManager.listGeneral(true);
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        int padding = AndroidUtilities.dp(12);
        layout.setPadding(padding, padding, padding, padding);

        BottomSheet[] holder = new BottomSheet[1];
        if (templates.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText(R.string.ShadNoTemplates);
            empty.setTextSize(15);
            empty.setPadding(0, padding, 0, padding);
            layout.addView(empty);
        }
        for (ShadModels.QuickTemplate template : templates) {
            layout.addView(templateRow(context, template, phoneNormalized, enterView, holder,
                    kind, () -> showSheet(context, kind, phoneNormalized, enterView)));
        }

        TextView add = new TextView(context);
        add.setText(R.string.ShadAddTemplate);
        add.setTextSize(16);
        add.setTypeface(Typeface.DEFAULT_BOLD);
        add.setPadding(0, padding, 0, padding);
        add.setOnClickListener(v -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            showEditDialog(context, null, kind, phoneNormalized, enterView,
                    () -> showSheet(context, kind, phoneNormalized, enterView));
        });
        layout.addView(add);

        ScrollView scrollView = new ScrollView(context);
        scrollView.addView(layout);
        BottomSheet.Builder builder = new BottomSheet.Builder(context);
        builder.setCustomView(scrollView);
        holder[0] = builder.show();
    }

    private static View templateRow(Context context, ShadModels.QuickTemplate template,
                                    String phoneNormalized, ChatActivityEnterView enterView,
                                    BottomSheet[] holder, int kind, Runnable refresh) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        int padding = AndroidUtilities.dp(10);
        row.setPadding(0, padding, 0, padding);
        row.setBackgroundResource(android.R.drawable.list_selector_background);

        TextView title = new TextView(context);
        title.setText(template.title != null ? template.title : "");
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(title);

        TextView body = new TextView(context);
        body.setText(template.applyTo(phoneNormalized));
        body.setTextSize(13);
        body.setGravity(Gravity.LEFT);
        row.addView(body);

        row.setOnClickListener(v -> {
            String text = template.applyTo(phoneNormalized);
            if (enterView != null) {
                enterView.setFieldText(text);
                enterView.setFieldFocused();
            }
            if (holder[0] != null) {
                holder[0].dismiss();
            }
        });
        row.setOnLongClickListener(v -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            showManageDialog(context, template, refresh);
            return true;
        });
        return row;
    }

    private static void showManageDialog(Context context, ShadModels.QuickTemplate template,
                                         Runnable refresh) {
        String[] items = new String[]{
                context.getString(R.string.ShadEditTemplate),
                context.getString(R.string.ShadDuplicateTemplate),
                context.getString(R.string.ShadMoveTemplateUp),
                context.getString(R.string.ShadMoveTemplateDown),
                template.enabled
                        ? context.getString(R.string.ShadDisableTemplate)
                        : context.getString(R.string.ShadEnableTemplate),
                context.getString(R.string.ShadDeleteTemplate),
        };
        new AlertDialog.Builder(context)
                .setTitle(template.title)
                .setItems(items, (d, which) -> {
            try {
                if (which == 0) {
                    showEditDialog(context, template, template.kind, null, null, refresh);
                    return;
                } else if (which == 1) {
                    QuickReplyManager.duplicate(template.id);
                } else if (which == 2) {
                    QuickReplyManager.move(template.id, -1);
                } else if (which == 3) {
                    QuickReplyManager.move(template.id, 1);
                } else if (which == 4) {
                    template.enabled = !template.enabled;
                    QuickReplyManager.update(template);
                } else if (which == 5) {
                    QuickReplyManager.delete(template.id);
                }
            } catch (Exception e) {
                Toast.makeText(context, e.getMessage(), Toast.LENGTH_LONG).show();
            }
            refresh.run();
                })
                .show();
    }

    private static void showEditDialog(Context context, ShadModels.QuickTemplate existing,
                                       int kind, String phoneNormalized,
                                       ChatActivityEnterView enterView, Runnable refresh) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        int padding = AndroidUtilities.dp(16);
        box.setPadding(padding, padding, padding, 0);

        EditText titleEdit = new EditText(context);
        titleEdit.setHint(R.string.ShadTemplateTitleHint);
        titleEdit.setSingleLine(true);
        if (existing != null) {
            titleEdit.setText(existing.title);
        }
        box.addView(titleEdit);

        EditText bodyEdit = new EditText(context);
        bodyEdit.setHint(R.string.ShadTemplateBodyHint);
        bodyEdit.setMinLines(2);
        if (existing != null) {
            bodyEdit.setText(existing.body);
        }
        box.addView(bodyEdit);

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(context.getString(existing == null
                ? R.string.ShadAddTemplate : R.string.ShadEditTemplate));
        builder.setView(box);
        builder.setPositiveButton(context.getString(R.string.ShadTemplateSave), (d, which) -> {
            String title = titleEdit.getText().toString().trim();
            String body = bodyEdit.getText().toString();
            try {
                if (existing == null) {
                    QuickReplyManager.add(kind, title, body);
                } else {
                    existing.title = title;
                    existing.body = body;
                    QuickReplyManager.update(existing);
                }
            } catch (Exception e) {
                Toast.makeText(context, e.getMessage(), Toast.LENGTH_LONG).show();
            }
            if (refresh != null) {
                refresh.run();
            }
        });
        builder.setNegativeButton(context.getString(R.string.ShadTemplateCancel), null);
        builder.show();
    }
}
