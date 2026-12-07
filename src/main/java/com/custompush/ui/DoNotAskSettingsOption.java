package com.custompush.ui;

import com.intellij.openapi.ui.DoNotAskOption;
import java.util.function.BooleanSupplier;
import org.jetbrains.annotations.NotNull;

/**
 * Java adapter for the platform {@link DoNotAskOption}.
 *
 * Kotlin's import of this interface resolves to the deprecated
 * {@code DialogWrapper.DoNotAskOption} subtype, so the checkbox state is
 * implemented here to keep the plugin free of deprecated platform APIs.
 */
public final class DoNotAskSettingsOption implements DoNotAskOption {

    private final BooleanSupplier isSuppressed;
    private final Runnable suppress;
    private final String message;

    public DoNotAskSettingsOption(
        @NotNull BooleanSupplier isSuppressed,
        @NotNull Runnable suppress,
        @NotNull String message
    ) {
        this.isSuppressed = isSuppressed;
        this.suppress = suppress;
        this.message = message;
    }

    @Override
    public boolean isToBeShown() {
        return !isSuppressed.getAsBoolean();
    }

    @Override
    public void setToBeShown(boolean toBeShown, int exitCode) {
        if (!toBeShown) {
            suppress.run();
        }
    }

    @Override
    public boolean canBeHidden() {
        return true;
    }

    @Override
    public boolean shouldSaveOptionsOnCancel() {
        return true;
    }

    @Override
    public @NotNull String getDoNotShowMessage() {
        return message;
    }
}
