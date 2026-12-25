package com.xart.sh.manager;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.shad.ShadApiClient;
import org.telegram.messenger.shad.ShadApiException;
import org.telegram.messenger.shad.ShadSession;
import org.telegram.messenger.shad.ShadSessionStore;
import org.telegram.messenger.utils.ShadTextUtils;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/** Native Shad-only shell. It never starts Telegram's ApplicationLoader or ConnectionsManager. */
public final class ShadHomeActivity extends Activity {
    private enum Tab { CHATS, ACCOUNTS, SETTINGS }

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, ShadApiClient> clients = new HashMap<>();
    private final AtomicLong loginGeneration = new AtomicLong();

    private ShadSessionStore sessionStore;
    private List<ShadSession> sessions = new ArrayList<>();
    private Tab selectedTab = Tab.CHATS;
    private boolean darkMode;
    private boolean showingProfile;
    private boolean showingLogin;
    private LinearLayout root;
    private LinearLayout header;
    private FrameLayout pageHost;
    private LinearLayout bottomNavigation;
    private ShadApiClient.LoginChallenge pendingLogin;
    private Conversation selectedConversation;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sessionStore = new ShadSessionStore(getApplicationContext());
        darkMode = getSharedPreferences("xartsh_appearance", MODE_PRIVATE).getBoolean("dark", false);
        buildShell();
        showChats();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (selectedConversation != null) {
            selectedConversation = null;
            bottomNavigation.setVisibility(View.VISIBLE);
            showChats();
        } else if (showingProfile) {
            showingProfile = false;
            showAccounts();
        } else if (showingLogin || pendingLogin != null) {
            showingLogin = false;
            loginGeneration.incrementAndGet();
            pendingLogin = null;
            if (selectedTab == Tab.ACCOUNTS) {
                showAccounts();
            } else {
                showChats();
            }
        } else {
            super.onBackPressed();
        }
    }

    private void buildShell() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(surface());

        header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(8), dp(12), dp(8));
        root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));

        pageHost = new FrameLayout(this);
        root.addView(pageHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bottomNavigation = new LinearLayout(this);
        bottomNavigation.setGravity(Gravity.CENTER);
        bottomNavigation.setPadding(dp(8), dp(4), dp(8), dp(4));
        bottomNavigation.setBackgroundColor(surface());
        root.addView(bottomNavigation, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58)));
        addTabButton("Chats", Tab.CHATS);
        addTabButton("Accounts", Tab.ACCOUNTS);
        addTabButton("Settings", Tab.SETTINGS);

        setContentView(root);
        applySystemBars();
    }

    private void addTabButton(String label, Tab tab) {
        TextView button = label(label, 13, tab == selectedTab ? accent() : secondaryText(), Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(v -> showTab(tab));
        bottomNavigation.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
    }

    private void showTab(Tab tab) {
        selectedConversation = null;
        pendingLogin = null;
        showingProfile = false;
        showingLogin = false;
        loginGeneration.incrementAndGet();
        selectedTab = tab;
        bottomNavigation.setVisibility(View.VISIBLE);
        refreshTabColors();
        if (tab == Tab.CHATS) {
            showChats();
        } else if (tab == Tab.ACCOUNTS) {
            showAccounts();
        } else {
            showSettings();
        }
    }

    private void refreshTabColors() {
        if (bottomNavigation == null) return;
        bottomNavigation.setBackgroundColor(surface());
        for (int i = 0; i < bottomNavigation.getChildCount(); i++) {
            TextView item = (TextView) bottomNavigation.getChildAt(i);
            Tab tab = Tab.values()[i];
            item.setTextColor(tab == selectedTab ? accent() : secondaryText());
        }
    }

    private void setHeader(String title, String subtitle, boolean showBack, Runnable action, String actionText) {
        header.removeAllViews();
        header.setBackgroundColor(surface());
        if (showBack) {
            TextView back = label("‹", 30, textColor(), Typeface.NORMAL);
            back.setGravity(Gravity.CENTER);
            header.addView(back, new LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT));
            back.setOnClickListener(v -> onBackPressed());
        }
        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        titleBlock.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(titleBlock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        titleBlock.addView(label(title, 19, textColor(), Typeface.BOLD));
        if (!TextUtils.isEmpty(subtitle)) {
            titleBlock.addView(label(subtitle, 12, secondaryText(), Typeface.NORMAL));
        }
        if (action != null) {
            TextView button = label(actionText == null ? "↻" : actionText, 15, accent(), Typeface.BOLD);
            button.setGravity(Gravity.CENTER);
            header.addView(button, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
            button.setOnClickListener(v -> action.run());
        }
    }

    private void showChats() {
        selectedTab = Tab.CHATS;
        refreshTabColors();
        setHeader("Chats", "صندوق یکپارچهٔ حساب‌های شاد", false, this::loadAllChats, "↻");
        showMessagePage("در حال دریافت گفتگوها…");
        loadAllChats();
    }

    private void loadAllChats() {
        io.execute(() -> {
            ArrayList<Conversation> all = new ArrayList<>();
            ArrayList<ShadSession> loadedSessions;
            StringBuilder warnings = new StringBuilder();
            try {
                loadedSessions = new ArrayList<>(sessionStore.getAll());
            } catch (Exception e) {
                postIfAlive(() -> showMessagePage("نشست‌های رمز‌شده باز نشدند. دوباره تلاش کنید."));
                return;
            }
            for (ShadSession session : loadedSessions) {
                try {
                    ShadApiClient client = clientFor(session);
                    JSONArray chats = client.getAllChats();
                    for (int i = 0; i < chats.length(); i++) {
                        JSONObject chat = chats.optJSONObject(i);
                        if (chat != null && !TextUtils.isEmpty(chat.optString("object_guid", ""))) {
                            all.add(new Conversation(session, chat));
                        }
                    }
                } catch (Exception e) {
                    if (warnings.length() > 0) warnings.append("\n");
                    warnings.append(maskedAccount(session)).append(": ").append(safeError(e));
                }
            }
            sessions = loadedSessions;
            String warningText = warnings.toString();
            postIfAlive(() -> {
                if (selectedTab != Tab.CHATS || selectedConversation != null) return;
                if (sessions.isEmpty()) {
                    showLoginPrompt("برای دیدن گفتگوها، ابتدا حساب شاد را اضافه کنید.");
                } else {
                    renderChats(all, warningText);
                }
            });
        });
    }

    private void renderChats(List<Conversation> conversations, String warnings) {
        setHeader("Chats", conversations.size() + " گفتگو از " + sessions.size() + " حساب", false,
                this::loadAllChats, "↻");
        LinearLayout list = vertical();
        if (!TextUtils.isEmpty(warnings)) {
            TextView warning = label("برخی حساب‌ها بارگذاری نشدند: " + warnings, 12, secondaryText(), Typeface.NORMAL);
            warning.setPadding(dp(16), dp(10), dp(16), dp(10));
            list.addView(warning);
        }
        if (conversations.isEmpty()) {
            list.addView(label(sessions.isEmpty() ? "هنوز حسابی اضافه نشده است." : "گفتگویی پیدا نشد.", 15, secondaryText(), Typeface.NORMAL),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(76)));
            TextView add = button("افزودن حساب شاد", true);
            list.addView(add, marginParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 16, 8, 16, 12));
            add.setOnClickListener(v -> showLoginForm());
        } else {
            for (Conversation conversation : conversations) {
                list.addView(conversationRow(conversation));
            }
        }
        setPage(wrapScroll(list));
    }

    private View conversationRow(Conversation conversation) {
        JSONObject chat = conversation.chat;
        JSONObject object = chat.optJSONObject("abs_object");
        String title = chatTitle(chat, object);
        String owner = maskedAccount(conversation.session);
        String preview = lastMessagePreview(chat);
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));
        TextView avatar = label(initials(title), 17, Color.WHITE, Typeface.BOLD);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(circle(accent()));
        row.addView(avatar, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout text = vertical();
        text.setPadding(dp(12), 0, dp(8), 0);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        text.addView(label(title, 16, textColor(), Typeface.BOLD));
        text.addView(label(preview, 13, secondaryText(), Typeface.NORMAL));
        text.addView(label("از حساب: " + owner, 11, secondaryText(), Typeface.NORMAL));
        int unread = chat.optInt("count_unseen", 0);
        if (unread > 0) {
            TextView badge = label(Integer.toString(unread), 12, Color.WHITE, Typeface.BOLD);
            badge.setGravity(Gravity.CENTER);
            badge.setPadding(dp(7), dp(3), dp(7), dp(3));
            badge.setBackground(rounded(accent(), dp(20)));
            row.addView(badge);
        }
        row.setBackgroundColor(surface());
        row.setOnClickListener(v -> openConversation(conversation));
        View divider = new View(this);
        divider.setBackgroundColor(dividerColor());
        LinearLayout cell = vertical();
        cell.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(74)));
        cell.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return cell;
    }

    private void openConversation(Conversation conversation) {
        selectedConversation = conversation;
        bottomNavigation.setVisibility(View.GONE);
        setHeader(chatTitle(conversation.chat, conversation.chat.optJSONObject("abs_object")),
                "از حساب " + maskedAccount(conversation.session), true, this::loadMessages, "↻");
        renderChatShell();
        loadMessages();
    }

    private LinearLayout messageList;
    private ScrollView messageScroll;
    private EditText composer;

    private void renderChatShell() {
        LinearLayout page = vertical();
        messageScroll = new ScrollView(this);
        messageList = vertical();
        messageList.setPadding(dp(12), dp(12), dp(12), dp(12));
        messageScroll.addView(messageList);
        page.addView(messageScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout compose = horizontal();
        compose.setGravity(Gravity.CENTER_VERTICAL);
        compose.setPadding(dp(8), dp(6), dp(8), dp(6));
        compose.setBackgroundColor(surface());
        composer = new EditText(this);
        composer.setSingleLine(false);
        composer.setMaxLines(4);
        composer.setHint("پیام");
        composer.setTextColor(textColor());
        composer.setHintTextColor(secondaryText());
        composer.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        compose.addView(composer, new LinearLayout.LayoutParams(0, dp(48), 1f));
        TextView quick = label("آماده", 12, accent(), Typeface.BOLD);
        quick.setGravity(Gravity.CENTER);
        compose.addView(quick, new LinearLayout.LayoutParams(dp(48), dp(48)));
        quick.setOnClickListener(v -> showQuickReplies(""));
        TextView send = label("ارسال", 14, accent(), Typeface.BOLD);
        send.setGravity(Gravity.CENTER);
        compose.addView(send, new LinearLayout.LayoutParams(dp(58), dp(48)));
        send.setOnClickListener(v -> sendCurrentMessage());
        page.addView(compose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pageHost.removeAllViews();
        pageHost.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void loadMessages() {
        Conversation conversation = selectedConversation;
        if (conversation == null) return;
        if (messageList != null) {
            messageList.removeAllViews();
            messageList.addView(label("در حال دریافت پیام‌ها…", 13, secondaryText(), Typeface.NORMAL));
        }
        io.execute(() -> {
            try {
                ShadApiClient client = clientFor(conversation.session);
                JSONObject response = client.getMessages(conversation.guid(), "FromMax", "", 100);
                JSONArray messages = response.optJSONArray("messages");
                if (messages == null) messages = new JSONArray();
                JSONArray finalMessages = messages;
                postIfAlive(() -> {
                    if (selectedConversation == conversation) renderMessages(finalMessages, conversation.session);
                });
            } catch (Exception e) {
                postIfAlive(() -> {
                    if (selectedConversation == conversation) {
                        messageList.removeAllViews();
                        messageList.addView(label("پیام‌ها بارگذاری نشدند: " + safeError(e), 13, secondaryText(), Typeface.NORMAL));
                    }
                });
            }
        });
    }

    private void renderMessages(JSONArray messages, ShadSession owner) {
        messageList.removeAllViews();
        if (messages.length() == 0) {
            messageList.addView(label("پیامی نیست.", 14, secondaryText(), Typeface.NORMAL));
            return;
        }
        for (int i = messages.length() - 1; i >= 0; i--) {
            JSONObject record = messages.optJSONObject(i);
            if (record != null) addMessageBubble(record, owner);
        }
        messageScroll.post(() -> messageScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void addMessageBubble(JSONObject record, ShadSession owner) {
        JSONObject content = record.optJSONObject("message");
        String text = content == null ? record.optString("text", "") : content.optString("text", "");
        String type = content == null ? "Text" : content.optString("type", "Text");
        if (TextUtils.isEmpty(text)) text = "[" + type + "]";
        text = ShadTextUtils.toLatinDigits(text);
        String author = content == null ? record.optString("author_object_guid", "")
                : content.optString("author_object_guid", "");
        boolean outgoing = !TextUtils.isEmpty(owner.shadUserGuid) && owner.shadUserGuid.equals(author);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(outgoing ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams outerParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        outerParams.setMargins(0, 0, 0, dp(8));
        messageList.addView(outer, outerParams);

        TextView bubble = label(text, 15, textColor(), Typeface.NORMAL);
        bubble.setPadding(dp(12), dp(9), dp(12), dp(9));
        bubble.setBackground(rounded(outgoing ? sentBubble() : receivedBubble(), dp(16)));
        outer.addView(bubble, new LinearLayout.LayoutParams(Math.min(getResources().getDisplayMetrics().widthPixels - dp(72), dp(320)), ViewGroup.LayoutParams.WRAP_CONTENT));

        List<ShadTextUtils.PhoneNumberMatch> numbers = ShadTextUtils.findIranianMobileNumbers(text);
        for (ShadTextUtils.PhoneNumberMatch number : numbers) {
            LinearLayout actions = horizontal();
            TextView copy = label("کپی " + number.displayValue, 12, accent(), Typeface.BOLD);
            copy.setPadding(dp(6), dp(5), dp(8), dp(5));
            actions.addView(copy);
            copy.setOnClickListener(v -> copyToClipboard("شماره", number.digitsOnly));
            TextView reply = label("پاسخ سریع", 12, accent(), Typeface.BOLD);
            reply.setPadding(dp(8), dp(5), dp(6), dp(5));
            actions.addView(reply);
            reply.setOnClickListener(v -> showQuickReplies(number.displayValue));
            outer.addView(actions);
        }
    }

    private void sendCurrentMessage() {
        Conversation conversation = selectedConversation;
        if (conversation == null || composer == null) return;
        String text = composer.getText().toString().trim();
        if (text.isEmpty()) return;
        composer.setEnabled(false);
        io.execute(() -> {
            try {
                clientFor(conversation.session).sendMessage(conversation.guid(), text, "");
                postIfAlive(() -> {
                    if (selectedConversation == conversation && composer != null) {
                        composer.setText("");
                        composer.setEnabled(true);
                    }
                    loadMessages();
                });
            } catch (Exception e) {
                postIfAlive(() -> {
                    if (composer != null) composer.setEnabled(true);
                    toast("ارسال پیام ناموفق بود: " + safeError(e));
                });
            }
        });
    }

    private void showQuickReplies(String phoneNumber) {
        String[] replies = TextUtils.isEmpty(phoneNumber)
                ? new String[]{"سلام، پیام شما را دریافت کردم.", "ممنون، بررسی می‌کنم.", "لطفاً جزئیات بیشتری بفرستید."}
                : new String[]{"سلام، دربارهٔ شمارهٔ " + ShadTextUtils.toLatinDigits(phoneNumber) + " پیام می‌دهم.",
                        "لطفاً دربارهٔ شمارهٔ " + ShadTextUtils.toLatinDigits(phoneNumber) + " توضیح بیشتری بدهید."};
        new AlertDialog.Builder(this)
                .setTitle("پاسخ آماده")
                .setItems(replies, (dialog, which) -> {
                    if (composer != null) composer.setText(replies[which]);
                    sendCurrentMessage();
                })
                .setNegativeButton("لغو", null)
                .show();
    }

    private void showAccounts() {
        selectedTab = Tab.ACCOUNTS;
        refreshTabColors();
        bottomNavigation.setVisibility(View.VISIBLE);
        setHeader("Accounts", "مدیریت نشست‌های رمز‌شده", false, this::reloadAccounts, "↻");
        showMessagePage("در حال خواندن حساب‌ها…");
        reloadAccounts();
    }

    private void reloadAccounts() {
        io.execute(() -> {
            try {
                List<ShadSession> loaded = new ArrayList<>(sessionStore.getAll());
                sessions = loaded;
                postIfAlive(() -> {
                    if (selectedTab == Tab.ACCOUNTS && selectedConversation == null && pendingLogin == null) {
                        renderAccounts();
                    }
                });
            } catch (Exception e) {
                postIfAlive(() -> showMessagePage("حساب‌ها باز نشدند: " + safeError(e)));
            }
        });
    }

    private void renderAccounts() {
        setHeader("Accounts", sessions.size() + " حساب شاد", false, this::reloadAccounts, "↻");
        LinearLayout list = vertical();
        TextView add = button("افزودن حساب", true);
        list.addView(add, marginParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 16, 12, 16, 12));
        add.setOnClickListener(v -> showLoginForm());
        if (sessions.isEmpty()) {
            list.addView(label("هیچ حسابی ذخیره نشده است.", 14, secondaryText(), Typeface.NORMAL), marginParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 16, 4, 16, 8));
        }
        for (ShadSession session : sessions) {
            list.addView(accountCard(session));
        }
        setPage(wrapScroll(list));
    }

    private View accountCard(ShadSession session) {
        LinearLayout card = vertical();
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(rounded(surface(), dp(14)));
        LinearLayout.LayoutParams params = marginParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12, 8, 12, 4);
        card.addView(label(TextUtils.isEmpty(session.displayName) ? "حساب شاد" : session.displayName, 16, textColor(), Typeface.BOLD));
        card.addView(label(ShadTextUtils.toLatinDigits(session.phoneNumber), 14, secondaryText(), Typeface.NORMAL));
        card.addView(label("شناسهٔ کاربر: " + (TextUtils.isEmpty(session.shadUserGuid) ? "—" : session.shadUserGuid), 12, secondaryText(), Typeface.NORMAL));
        LinearLayout actions = horizontal();
        TextView profile = label("پروفایل", 13, accent(), Typeface.BOLD);
        TextView copy = label("کپی شماره", 13, accent(), Typeface.BOLD);
        TextView remove = label("حذف", 13, secondaryText(), Typeface.BOLD);
        for (TextView action : new TextView[]{profile, copy, remove}) {
            action.setGravity(Gravity.CENTER);
            action.setPadding(dp(10), dp(10), dp(10), dp(4));
            actions.addView(action, new LinearLayout.LayoutParams(0, dp(42), 1f));
        }
        card.addView(actions);
        profile.setOnClickListener(v -> showProfile(session));
        copy.setOnClickListener(v -> copyToClipboard("شماره", ShadTextUtils.toLatinDigits(session.phoneNumber).replaceAll("[^0-9]", "")));
        remove.setOnClickListener(v -> confirmDeleteAccount(session));
        card.setOnClickListener(v -> {
            getSharedPreferences("xartsh_accounts", MODE_PRIVATE).edit().putString("last_account", session.accountId).apply();
            toast("گفتگوهای این حساب در صندوق یکپارچه نمایش داده می‌شوند.");
        });
        return cardWithMargin(card, params);
    }

    private void showProfile(ShadSession session) {
        showingProfile = true;
        setHeader("Profile", maskedAccount(session), true, null, null);
        bottomNavigation.setVisibility(View.VISIBLE);
        LinearLayout details = vertical();
        details.setPadding(dp(18), dp(16), dp(18), dp(16));
        details.addView(label("در حال دریافت پروفایل…", 14, secondaryText(), Typeface.NORMAL));
        setPage(wrapScroll(details));
        io.execute(() -> {
            JSONObject profile = new JSONObject();
            String error = "";
            try {
                profile = clientFor(session).getUserInfo();
            } catch (Exception e) {
                error = safeError(e);
            }
            JSONObject finalProfile = profile;
            String finalError = error;
            postIfAlive(() -> {
                if (selectedTab == Tab.ACCOUNTS && selectedConversation == null && showingProfile) {
                    renderProfile(session, finalProfile, finalError);
                }
            });
        });
    }

    private void renderProfile(ShadSession session, JSONObject profile, String error) {
        showingProfile = true;
        setHeader("Profile", maskedAccount(session), true, null, null);
        LinearLayout details = vertical();
        details.setPadding(dp(18), dp(16), dp(18), dp(16));
        if (!TextUtils.isEmpty(error)) {
            details.addView(label("اطلاعات آنلاین دریافت نشد: " + error, 13, secondaryText(), Typeface.NORMAL));
        }
        addDetail(details, "نام", profile.optString("first_name", session.displayName));
        addDetail(details, "نام کاربری", profile.optString("username", "—"));
        addDetail(details, "شناسهٔ شاد", profile.optString("user_guid", session.shadUserGuid));
        addDetail(details, "حساب مالک", TextUtils.isEmpty(session.displayName) ? session.phoneNumber : session.displayName);
        LinearLayout phoneRow = horizontal();
        phoneRow.setGravity(Gravity.CENTER_VERTICAL);
        phoneRow.addView(label("شماره", 13, secondaryText(), Typeface.NORMAL), new LinearLayout.LayoutParams(0, dp(42), 1f));
        TextView phone = label(ShadTextUtils.toLatinDigits(session.phoneNumber), 15, textColor(), Typeface.BOLD);
        phoneRow.addView(phone);
        TextView copy = label("کپی", 13, accent(), Typeface.BOLD);
        copy.setPadding(dp(12), 0, 0, 0);
        phoneRow.addView(copy);
        copy.setOnClickListener(v -> copyToClipboard("شماره", ShadTextUtils.toLatinDigits(session.phoneNumber).replaceAll("[^0-9]", "")));
        details.addView(phoneRow);
        setPage(wrapScroll(details));
    }

    private void addDetail(LinearLayout parent, String title, String value) {
        LinearLayout row = vertical();
        row.setPadding(0, dp(8), 0, dp(8));
        row.addView(label(title, 12, secondaryText(), Typeface.NORMAL));
        row.addView(label(TextUtils.isEmpty(value) ? "—" : ShadTextUtils.toLatinDigits(value), 15, textColor(), Typeface.NORMAL));
        parent.addView(row);
        View divider = new View(this);
        divider.setBackgroundColor(dividerColor());
        parent.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
    }

    private void confirmDeleteAccount(ShadSession session) {
        new AlertDialog.Builder(this)
                .setTitle("حذف حساب")
                .setMessage("نشست رمز‌شدهٔ " + maskedAccount(session) + " از این دستگاه حذف شود؟")
                .setNegativeButton("لغو", null)
                .setPositiveButton("حذف", (dialog, which) -> io.execute(() -> {
                    try {
                        sessionStore.delete(session.accountId);
                        clients.remove(session.accountId);
                        postIfAlive(this::showAccounts);
                    } catch (IOException e) {
                        postIfAlive(() -> toast("حذف حساب ناموفق بود."));
                    }
                }))
                .show();
    }

    private void showLoginPrompt(String message) {
        setHeader("xArt Sh", "شاد", false, null, null);
        LinearLayout page = vertical();
        page.setGravity(Gravity.CENTER);
        page.setPadding(dp(24), dp(24), dp(24), dp(24));
        page.addView(label(message, 16, textColor(), Typeface.NORMAL));
        TextView login = button("افزودن حساب شاد", true);
        page.addView(login, marginParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 0, 20, 0, 0));
        login.setOnClickListener(v -> showLoginForm());
        setPage(page);
    }

    private void showLoginForm() {
        pendingLogin = null;
        showingProfile = false;
        showingLogin = true;
        loginGeneration.incrementAndGet();
        setHeader("ورود به شاد", "کد پیامکی فقط برای همین مرحله در حافظه می‌ماند", true, null, null);
        LinearLayout form = vertical();
        form.setPadding(dp(20), dp(20), dp(20), dp(20));
        form.addView(label("شمارهٔ تلفن حساب شاد", 15, textColor(), Typeface.BOLD));
        EditText phone = input("+98 912 000 0000", InputType.TYPE_CLASS_PHONE);
        form.addView(phone, marginParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 0, 8, 0, 12));
        TextView request = button("دریافت کد پیامکی", true);
        form.addView(request, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        request.setOnClickListener(v -> {
            String phoneNumber = phone.getText().toString().trim();
            if (phoneNumber.isEmpty()) {
                phone.setError("شماره را وارد کنید");
                return;
            }
            request.setEnabled(false);
            request.setText("در حال ارسال درخواست…");
            long attempt = loginGeneration.get();
            io.execute(() -> {
                try {
                    ShadApiClient.LoginChallenge challenge = ShadApiClient.requestSmsCode(phoneNumber);
                    postIfAlive(() -> {
                        if (loginGeneration.get() != attempt) return;
                        pendingLogin = challenge;
                        showCodeForm(challenge);
                    });
                } catch (Exception e) {
                    postIfAlive(() -> {
                        if (loginGeneration.get() != attempt) return;
                        request.setEnabled(true);
                        request.setText("دریافت کد پیامکی");
                        toast("درخواست کد انجام نشد: " + safeError(e));
                    });
                }
            });
        });
        setPage(form);
    }

    private void showCodeForm(ShadApiClient.LoginChallenge challenge) {
        setHeader("تأیید ورود", "کد برای " + challenge.getMaskedPhoneNumber() + " فرستاده شد", true, null, null);
        LinearLayout form = vertical();
        form.setPadding(dp(20), dp(20), dp(20), dp(20));
        form.addView(label("کد پیامکی شاد", 15, textColor(), Typeface.BOLD));
        EditText code = input("کد ورود", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        form.addView(code, marginParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 0, 8, 0, 12));
        TextView verify = button("تأیید و افزودن حساب", true);
        form.addView(verify, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        verify.setOnClickListener(v -> {
            String value = code.getText().toString().trim();
            if (value.isEmpty()) {
                code.setError("کد را وارد کنید");
                return;
            }
            verify.setEnabled(false);
            verify.setText("در حال تأیید…");
            long attempt = loginGeneration.get();
            io.execute(() -> {
                try {
                    ShadSession session = ShadApiClient.verifySmsCode(challenge, value);
                    if (loginGeneration.get() != attempt) return;
                    sessionStore.save(session);
                    postIfAlive(() -> {
                        if (loginGeneration.get() != attempt) return;
                        pendingLogin = null;
                        showingLogin = false;
                        loginGeneration.incrementAndGet();
                        sessions.add(session);
                        selectedTab = Tab.CHATS;
                        showChats();
                    });
                } catch (Exception e) {
                    postIfAlive(() -> {
                        if (loginGeneration.get() != attempt) return;
                        verify.setEnabled(true);
                        verify.setText("تأیید و افزودن حساب");
                        toast("ورود انجام نشد: " + safeError(e));
                    });
                }
            });
        });
        setPage(form);
    }

    private void showSettings() {
        setHeader("Settings", "xArt Sh · 1.05", false, null, null);
        LinearLayout page = vertical();
        page.setPadding(dp(18), dp(18), dp(18), dp(18));
        TextView theme = button(darkMode ? "تم روشن" : "تم تیره", false);
        page.addView(theme, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        theme.setOnClickListener(v -> {
            darkMode = !darkMode;
            getSharedPreferences("xartsh_appearance", MODE_PRIVATE).edit().putBoolean("dark", darkMode).apply();
            applySystemBars();
            showSettings();
        });
        TextView support = button("پشتیبانی: @idofss", false);
        page.addView(support, marginParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 0, 10, 0, 0));
        support.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/idofss")));
            } catch (Exception e) {
                toast("پیوند پشتیبانی باز نشد.");
            }
        });
        page.addView(label("فقط قابلیت‌هایی که در مرجع عمومی API شاد پیاده شده‌اند فعال هستند. به‌روزرسانی زنده و ورود با چالش 2FA هنوز در این نسخه موجود نیست.",
                13, secondaryText(), Typeface.NORMAL), marginParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 18, 0, 0));
        setPage(page);
    }

    private void showMessagePage(String text) {
        TextView message = label(text, 14, secondaryText(), Typeface.NORMAL);
        message.setGravity(Gravity.CENTER);
        pageHost.removeAllViews();
        pageHost.addView(message, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void setPage(View view) {
        pageHost.removeAllViews();
        pageHost.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private ScrollView wrapScroll(View content) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(surface());
        scroll.addView(content);
        return scroll;
    }

    private ShadApiClient clientFor(ShadSession session) throws IOException, GeneralSecurityException {
        ShadApiClient client = clients.get(session.accountId);
        if (client == null) {
            client = ShadApiClient.fromSession(session);
            clients.put(session.accountId, client);
        }
        return client;
    }

    private static String chatTitle(JSONObject chat, JSONObject object) {
        if (object == null) object = new JSONObject();
        String title = object.optString("title", "").trim();
        if (!title.isEmpty()) return title;
        String first = object.optString("first_name", "").trim();
        String last = object.optString("last_name", "").trim();
        String name = (first + " " + last).trim();
        return name.isEmpty() ? chat.optString("object_guid", "گفتگو") : name;
    }

    private static String lastMessagePreview(JSONObject chat) {
        JSONObject last = chat.optJSONObject("last_message");
        if (last != null) {
            JSONObject message = last.optJSONObject("message");
            String text = message == null ? last.optString("text", "") : message.optString("text", "");
            if (!TextUtils.isEmpty(text)) return ShadTextUtils.toLatinDigits(text);
        }
        return TextUtils.isEmpty(chat.optString("last_message_id", "")) ? "بدون پیام" : "گفتگو را برای دیدن پیام‌ها باز کنید";
    }

    private static String initials(String text) {
        if (TextUtils.isEmpty(text)) return "S";
        return text.substring(0, 1).toUpperCase();
    }

    private String maskedAccount(ShadSession session) {
        if (!TextUtils.isEmpty(session.displayName)) {
            return ShadTextUtils.toLatinDigits(session.displayName);
        }
        String phone = ShadTextUtils.toLatinDigits(session.phoneNumber);
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.length() < 7) return phone;
        return digits.substring(0, 3) + "••••" + digits.substring(digits.length() - 3);
    }

    private void copyToClipboard(String label, String value) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, ShadTextUtils.toLatinDigits(value)));
            toast("کپی شد");
        }
    }

    private String safeError(Exception error) {
        if (error instanceof ShadApiException) {
            return ((ShadApiException) error).status;
        }
        if (error instanceof IOException) return "خطای ارتباط یا پاسخ سرور";
        if (error instanceof GeneralSecurityException) return "خطای امنیتی نشست";
        return "عملیات ناموفق بود";
    }

    private void postIfAlive(Runnable action) {
        main.post(() -> {
            if (!isFinishing() && !isDestroyed()) action.run();
        });
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private void applySystemBars() {
        Window window = getWindow();
        if (window == null) return;
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(surface());
        int sdk = android.os.Build.VERSION.SDK_INT;
        int navigationColor = !darkMode && sdk < 26 ? Color.rgb(36, 36, 36) : surface();
        window.setNavigationBarColor(navigationColor);
        if (sdk >= 23) {
            int flags = darkMode ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (!darkMode && sdk >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            window.getDecorView().setSystemUiVisibility(flags);
        }
        if (root != null) root.setBackgroundColor(surface());
        if (header != null) header.setBackgroundColor(surface());
        if (bottomNavigation != null) bottomNavigation.setBackgroundColor(surface());
    }

    private int surface() { return darkMode ? Color.rgb(18, 18, 18) : Color.WHITE; }
    private int textColor() { return darkMode ? Color.WHITE : Color.rgb(20, 20, 20); }
    private int secondaryText() { return darkMode ? Color.rgb(175, 175, 175) : Color.rgb(110, 110, 110); }
    private int accent() { return darkMode ? Color.rgb(200, 230, 214) : Color.rgb(20, 115, 75); }
    private int dividerColor() { return darkMode ? Color.rgb(48, 48, 48) : Color.rgb(235, 235, 235); }
    private int sentBubble() { return darkMode ? Color.rgb(35, 65, 53) : Color.rgb(225, 244, 233); }
    private int receivedBubble() { return darkMode ? Color.rgb(43, 43, 43) : Color.rgb(242, 242, 242); }
    private int dp(float value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }

    private TextView label(String value, int sizeSp, int color, int style) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        view.setTypeface(Typeface.DEFAULT, style);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView button(String value, boolean primary) {
        TextView view = label(value, 14, primary ? Color.WHITE : accent(), Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(12), 0, dp(12), 0);
        view.setBackground(rounded(primary ? accent() : receivedBubble(), dp(12)));
        return view;
    }

    private EditText input(String hint, int inputType) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setHint(hint);
        edit.setInputType(inputType);
        edit.setTextColor(textColor());
        edit.setHintTextColor(secondaryText());
        edit.setPadding(dp(12), dp(8), dp(12), dp(8));
        edit.setBackground(rounded(receivedBubble(), dp(10)));
        return edit;
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(surface());
        return layout;
    }

    private LinearLayout horizontal() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setBackgroundColor(surface());
        return layout;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private GradientDrawable circle(int color) {
        GradientDrawable drawable = rounded(color, dp(32));
        drawable.setShape(GradientDrawable.OVAL);
        return drawable;
    }

    private LinearLayout.LayoutParams marginParams(int width, int height, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return params;
    }

    private View cardWithMargin(View card, LinearLayout.LayoutParams params) {
        LinearLayout wrapper = vertical();
        wrapper.setPadding(0, 0, 0, 0);
        wrapper.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        wrapper.setLayoutParams(params);
        return wrapper;
    }

    private static final class Conversation {
        final ShadSession session;
        final JSONObject chat;
        Conversation(ShadSession session, JSONObject chat) {
            this.session = session;
            this.chat = chat;
        }
        String guid() { return chat.optString("object_guid", ""); }
    }
}
