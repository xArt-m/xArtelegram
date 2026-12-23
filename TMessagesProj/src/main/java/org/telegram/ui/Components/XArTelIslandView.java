package org.telegram.ui.Components;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;

/**
 * xArt "Hyper Island": a swipable capsule pinned to the top of the chat list and chats.
 * Pages (swipe left/right): chat status (typing / last seen / members), connection + proxy,
 * and the activated accounts. Tapping opens a floating bubble to toggle proxies and switch
 * accounts. Incoming private-chat messages expand the island with sender + message text.
 */
public class XArTelIslandView extends FrameLayout implements NotificationCenter.NotificationCenterDelegate {

    private static final int PAGE_TYPE_CHAT = 0;
    private static final int PAGE_TYPE_CONNECTION = 1;
    private static final int PAGE_TYPE_ACCOUNT = 2;

    private static final long EXPAND_DURATION_MS = 4500;

    private final BaseFragment fragment;

    private final LinearLayout capsule;
    private final LinearLayout mainRow;
    private final View statusDot;
    private final TextView primaryText;
    private final LinearLayout expandedRow;
    private final TextView senderText;
    private final TextView messageText;

    private final ArrayList<Page> pages = new ArrayList<>();
    private int currentPage;

    private long chatDialogId;
    private boolean attached;
    private boolean pageAnimating;

    private final NotificationCenter.ObserversGroup[] accountGroups = new NotificationCenter.ObserversGroup[UserConfig.MAX_ACCOUNT_COUNT];
    private NotificationCenter.ObserversGroup globalGroup;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!attached) {
                return;
            }
            bindPage();
            postDelayed(this, 1000);
        }
    };

    private final Runnable collapseRunnable = new Runnable() {
        @Override
        public void run() {
            collapseNotification();
        }
    };

    private static class Page {
        final int type;
        final int account;

        Page(int type, int account) {
            this.type = type;
            this.account = account;
        }
    }

    public XArTelIslandView(Context context, BaseFragment fragment) {
        super(context);
        this.fragment = fragment;

        capsule = new LinearLayout(context);
        capsule.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xF21B1B1D);
        background.setCornerRadius(dp(100));
        background.setStroke(dp(1), 0x2EFFFFFF);
        capsule.setBackground(background);
        capsule.setClipChildren(false);

        mainRow = new LinearLayout(context);
        mainRow.setOrientation(LinearLayout.HORIZONTAL);
        mainRow.setGravity(Gravity.CENTER_VERTICAL);
        mainRow.setPadding(dp(14), dp(7), dp(14), dp(7));

        statusDot = new View(context);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(Color.GREEN);
        statusDot.setBackground(dot);
        mainRow.addView(statusDot, new LinearLayout.LayoutParams(dp(7), dp(7)));

        LinearLayout.LayoutParams dotParams = (LinearLayout.LayoutParams) statusDot.getLayoutParams();
        dotParams.rightMargin = dp(8);
        statusDot.setLayoutParams(dotParams);

        primaryText = new TextView(context);
        primaryText.setTextSize(13);
        primaryText.setTypeface(AndroidUtilities.bold());
        primaryText.setSingleLine(true);
        primaryText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        primaryText.setTextColor(Color.WHITE);
        primaryText.setMaxWidth(dp(280));
        mainRow.addView(primaryText, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        capsule.addView(mainRow, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        expandedRow = new LinearLayout(context);
        expandedRow.setOrientation(LinearLayout.VERTICAL);
        expandedRow.setPadding(dp(14), dp(2), dp(14), dp(8));
        expandedRow.setVisibility(GONE);

        senderText = new TextView(context);
        senderText.setTextSize(12.5f);
        senderText.setTypeface(AndroidUtilities.bold());
        senderText.setSingleLine(true);
        senderText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        senderText.setTextColor(Color.WHITE);
        senderText.setMaxWidth(dp(280));
        expandedRow.addView(senderText, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        messageText = new TextView(context);
        messageText.setTextSize(12);
        messageText.setMaxLines(2);
        messageText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        messageText.setTextColor(0xB3FFFFFF);
        messageText.setMaxWidth(dp(280));
        expandedRow.addView(messageText, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        capsule.addView(expandedRow, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        addView(capsule, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        rebuildPages();
        bindPage();

        setOnTouchListener(this::onTouch);
    }

    /** In ChatActivity the island starts with the chat status page (typing, last seen, members). */
    public void setChatContext(long dialogId) {
        if (chatDialogId != dialogId) {
            chatDialogId = dialogId;
            currentPage = 0;
            rebuildPages();
            bindPage();
        }
    }

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            accountGroups[a] = NotificationCenter.getInstance(a).createObserversGroup(this)
                    .add(NotificationCenter.didReceiveNewMessages)
                    .add(NotificationCenter.didUpdateConnectionState)
                    .add(NotificationCenter.userInfoDidLoad);
        }
        globalGroup = NotificationCenter.getGlobalInstance().createObserversGroup(this)
                .add(NotificationCenter.activeAccountChanged)
                .add(NotificationCenter.proxySettingsChanged);
        removeCallbacks(tickRunnable);
        postDelayed(tickRunnable, 1000);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        attached = false;
        removeCallbacks(tickRunnable);
        removeCallbacks(collapseRunnable);
        for (int a = 0; a < accountGroups.length; a++) {
            if (accountGroups[a] != null) {
                accountGroups[a].removeAllObservers();
                accountGroups[a] = null;
            }
        }
        if (globalGroup != null) {
            globalGroup.removeAllObservers();
            globalGroup = null;
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (!attached) {
            return;
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread(() -> {
                if (attached) {
                    handleNotification(id, account, args);
                }
            });
            return;
        }
        handleNotification(id, account, args);
    }

    private void handleNotification(int id, int account, Object[] args) {
        if (id == NotificationCenter.didReceiveNewMessages) {
            onNewMessages(account, args);
            bindPage();
        } else if (id == NotificationCenter.activeAccountChanged) {
            rebuildPages();
            bindPage();
        } else {
            bindPage();
        }
    }

    @SuppressWarnings("unchecked")
    private void onNewMessages(int account, Object[] args) {
        if (account != UserConfig.selectedAccount || args == null || args.length < 3) {
            return;
        }
        if (args[0] == null || !(args[1] instanceof ArrayList)) {
            return;
        }
        final long dialogId = (Long) args[0];
        final boolean scheduled = args[2] instanceof Boolean && (Boolean) args[2];
        if (scheduled || !DialogObject.isUserDialog(dialogId)) {
            return;
        }
        final ArrayList<?> messages = (ArrayList<?>) args[1];
        MessageObject last = null;
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof MessageObject) {
                final MessageObject object = (MessageObject) messages.get(i);
                if (!object.isOut()) {
                    last = object;
                    break;
                }
            }
        }
        if (last == null || last.messageOwner == null) {
            return;
        }
        // Ignore history loads: only fresh messages expand the island.
        if (Math.abs(System.currentTimeMillis() / 1000 - last.messageOwner.date) > 120) {
            return;
        }
        CharSequence text = last.messageText;
        if (text == null || text.length() == 0) {
            text = last.messageOwner.message;
        }
        if (text == null || text.length() == 0) {
            return;
        }
        showNotification(DialogObject.getName(account, dialogId), text);
    }

    private void showNotification(String sender, CharSequence text) {
        if (sender == null || sender.length() == 0) {
            return;
        }
        senderText.setText(sender);
        messageText.setText(text);
        expandedRow.setVisibility(VISIBLE);
        expandedRow.setAlpha(0f);
        expandedRow.animate().alpha(1f).setDuration(160).start();
        capsule.animate().scaleX(1.03f).scaleY(1.03f).setDuration(140).withEndAction(() ->
                capsule.animate().scaleX(1f).scaleY(1f).setDuration(140).start()).start();
        removeCallbacks(collapseRunnable);
        postDelayed(collapseRunnable, EXPAND_DURATION_MS);
    }

    private void collapseNotification() {
        if (expandedRow.getVisibility() == GONE) {
            return;
        }
        expandedRow.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            expandedRow.setVisibility(GONE);
            expandedRow.setAlpha(1f);
        }).start();
    }

    private void rebuildPages() {
        pages.clear();
        if (chatDialogId != 0) {
            pages.add(new Page(PAGE_TYPE_CHAT, 0));
        }
        pages.add(new Page(PAGE_TYPE_CONNECTION, 0));
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.isValidAccount(a)) {
                pages.add(new Page(PAGE_TYPE_ACCOUNT, a));
            }
        }
        if (currentPage >= pages.size()) {
            currentPage = pages.size() - 1;
        }
        if (currentPage < 0) {
            currentPage = 0;
        }
    }

    private void bindPage() {
        if (pages.isEmpty()) {
            rebuildPages();
        }
        if (pages.isEmpty()) {
            primaryText.setText("");
            return;
        }
        if (currentPage >= pages.size()) {
            currentPage = pages.size() - 1;
        }
        final Page page = pages.get(currentPage);
        final GradientDrawable dotBackground = (GradientDrawable) statusDot.getBackground();
        switch (page.type) {
            case PAGE_TYPE_CHAT:
                primaryText.setText(getChatText());
                if (dotBackground != null) {
                    dotBackground.setColor(0xFF31D158);
                }
                break;
            case PAGE_TYPE_CONNECTION:
                primaryText.setText(getConnectionText());
                if (dotBackground != null) {
                    dotBackground.setColor(getConnectionColor());
                }
                break;
            default:
                primaryText.setText(getAccountText(page.account));
                if (dotBackground != null) {
                    dotBackground.setColor(page.account == UserConfig.selectedAccount ? 0xFF0A84FF : 0x808E8E93);
                }
                break;
        }
    }

    private CharSequence getChatText() {
        final int account = UserConfig.selectedAccount;
        final MessagesController mc = MessagesController.getInstance(account);
        final long dialogId = chatDialogId;
        if (dialogId == 0) {
            return "";
        }
        if (DialogObject.isUserDialog(dialogId)) {
            final CharSequence printing = mc.getPrintingString(dialogId, 0, true);
            if (printing != null && printing.length() > 0) {
                return printing;
            }
            final TLRPC.User user = mc.getUser(dialogId);
            if (user != null) {
                return LocaleController.formatUserStatus(account, user);
            }
            return DialogObject.getName(account, dialogId);
        }
        if (DialogObject.isEncryptedDialog(dialogId)) {
            return DialogObject.getStatus(account, dialogId);
        }
        final TLRPC.Chat chat = mc.getChat(-dialogId);
        if (chat == null) {
            return DialogObject.getName(account, dialogId);
        }
        final TLRPC.ChatFull info = mc.getChatFull(-dialogId);
        final int onlineCount = info != null ? info.online_count : 0;
        final CharSequence subtitle = ChatAvatarContainer.getChatSubtitle(chat, info, onlineCount);
        if (subtitle != null && subtitle.length() > 0) {
            return subtitle;
        }
        if (chat.title != null) {
            return chat.title;
        }
        return DialogObject.getName(account, dialogId);
    }

    private CharSequence getConnectionText() {
        String text;
        final int state = ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState();
        switch (state) {
            case ConnectionsManager.ConnectionStateWaitingForNetwork:
                text = LocaleController.getString(R.string.WaitingForNetwork);
                break;
            case ConnectionsManager.ConnectionStateConnecting:
                text = LocaleController.getString(R.string.Connecting);
                break;
            case ConnectionsManager.ConnectionStateUpdating:
                text = LocaleController.getString(R.string.Updating);
                break;
            case ConnectionsManager.ConnectionStateConnectingToProxy:
                text = LocaleController.getString(R.string.ConnectingToProxy);
                break;
            default:
                text = LocaleController.getString(R.string.Connected);
                break;
        }
        if (SharedConfig.isProxyEnabled() && SharedConfig.currentProxy != null) {
            text = text + " · " + getProxyAddress(SharedConfig.currentProxy);
        }
        return text;
    }

    private int getConnectionColor() {
        final int state = ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState();
        switch (state) {
            case ConnectionsManager.ConnectionStateConnected:
                return 0xFF31D158;
            case ConnectionsManager.ConnectionStateConnectingToProxy:
                return 0xFF0A84FF;
            case ConnectionsManager.ConnectionStateWaitingForNetwork:
                return 0xFFFF9F0A;
            default:
                return 0xFFFFD60A;
        }
    }

    private CharSequence getAccountText(int account) {
        final TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
        if (user != null) {
            final String name = UserObject.getUserName(user);
            if (name != null && name.length() > 0) {
                return name;
            }
        }
        return LocaleController.formatString(R.string.XArtIslandAccount, account + 1);
    }

    private static String getProxyAddress(SharedConfig.ProxyInfo info) {
        if (info == null || info.settings == null) {
            return "";
        }
        return info.settings.getAddress() + ":" + info.settings.getPort();
    }

    private boolean onTouch(View v, MotionEvent event) {
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                dragging = false;
                decided = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!decided) {
                    final float dx = event.getX() - downX;
                    final float dy = event.getY() - downY;
                    final float slop = dp(24);
                    if (Math.abs(dx) > slop || Math.abs(dy) > slop) {
                        decided = true;
                        dragging = Math.abs(dx) > Math.abs(dy);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (dragging && Math.abs(event.getX() - downX) > dp(40)) {
                    switchPage(event.getX() < downX ? 1 : -1);
                } else if (!decided) {
                    openBubble();
                }
                dragging = false;
                decided = false;
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                decided = false;
                return true;
        }
        return true;
    }

    private float downX;
    private float downY;
    private boolean dragging;
    private boolean decided;

    private void switchPage(final int delta) {
        if (pageAnimating || pages.size() < 2) {
            return;
        }
        currentPage = (currentPage + delta + pages.size()) % pages.size();
        pageAnimating = true;
        final float width = Math.max(getWidth(), dp(120));
        mainRow.animate().translationX(delta > 0 ? -width : width).alpha(0f).setDuration(150).withEndAction(() -> {
            bindPage();
            mainRow.setTranslationX(delta > 0 ? width : -width);
            mainRow.animate().translationX(0f).alpha(1f).setDuration(150).withEndAction(() -> pageAnimating = false).start();
        }).start();
    }

    private void openBubble() {
        if (fragment == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        if (context == null) {
            context = getContext();
        }
        final ArrayList<CharSequence> items = new ArrayList<>();
        final ArrayList<Runnable> actions = new ArrayList<>();

        final boolean proxyOn = SharedConfig.isProxyEnabled() && SharedConfig.currentProxy != null;
        items.add(proxyOn
                ? LocaleController.formatString(R.string.XArtIslandProxyOn, getProxyAddress(SharedConfig.currentProxy))
                : LocaleController.getString(R.string.XArtIslandProxyOff));
        actions.add(() -> {
            if (SharedConfig.isProxyEnabled() && SharedConfig.currentProxy != null) {
                setProxyEnabled(null);
            } else if (SharedConfig.currentProxy != null) {
                setProxyEnabled(SharedConfig.currentProxy);
            }
        });

        for (final SharedConfig.ProxyInfo info : SharedConfig.proxyList) {
            items.add(getProxyAddress(info));
            actions.add(() -> setProxyEnabled(info));
        }

        int accountCount = 0;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.isValidAccount(a)) {
                accountCount++;
            }
        }
        if (accountCount > 1) {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (!UserConfig.isValidAccount(a)) {
                    continue;
                }
                final int account = a;
                CharSequence label = getAccountText(a);
                if (a == UserConfig.selectedAccount) {
                    label = label + " •";
                }
                items.add(label);
                actions.add(() -> switchAccount(account));
            }
        }

        final AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(LocaleController.getString(R.string.XArtIslandAccounts));
        builder.setItems(items.toArray(new CharSequence[0]), (dialog, index) -> {
            if (index >= 0 && index < actions.size()) {
                actions.get(index).run();
            }
        });
        fragment.showDialog(builder.create());
    }

    private void switchAccount(int account) {
        if (account == UserConfig.selectedAccount || !UserConfig.isValidAccount(account)) {
            return;
        }
        final LaunchActivity launchActivity = LaunchActivity.instance;
        if (launchActivity != null) {
            launchActivity.switchToAccount(account, false);
        }
    }

    private void setProxyEnabled(SharedConfig.ProxyInfo info) {
        final SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
        if (info == null) {
            editor.putBoolean("proxy_enabled", false);
            editor.apply();
            ConnectionsManager.setProxySettings(false, null);
        } else {
            editor.putBoolean("proxy_enabled", true);
            info.settings.toSharedPreferences(editor);
            editor.apply();
            SharedConfig.currentProxy = info;
            ConnectionsManager.setProxySettings(true, info.settings);
        }
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
        bindPage();
    }
}
