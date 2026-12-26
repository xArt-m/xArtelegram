package org.telegram.messenger.shadservice.ui;

import android.annotation.SuppressLint;

import org.telegram.ui.ActionBar.BaseFragment;

/**
 * Base for screens which must not touch Telegram's MTProto runtime.
 *
 * <p>BaseFragment.onFragmentDestroy() cancels requests through
 * ConnectionsManager and MessagesStorage.  Shad screens intentionally do not
 * call that implementation: doing so would initialize stock Telegram account
 * infrastructure even though no Telegram login was performed.  The local UI
 * cleanup below is sufficient for these self-contained screens.</p>
 */
public abstract class ShadBaseFragment extends BaseFragment {

    @Override
    @SuppressLint("CallSuper")
    public void onFragmentDestroy() {
        isFinished = true;
        if (actionBar != null) {
            actionBar.setEnabled(false);
        }
        if (simpleActionBar != null) {
            simpleActionBar.setEnabled(false);
        }
        if (sheetsStack != null) {
            for (int i = sheetsStack.size() - 1; i >= 0; i--) {
                AttachedSheet sheet = sheetsStack.get(i);
                sheet.setLastVisible(false);
                sheet.dismiss();
                sheetsStack.remove(i);
            }
        }
    }
}
