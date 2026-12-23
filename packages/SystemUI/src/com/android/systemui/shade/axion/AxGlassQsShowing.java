/*
 * Copyright (C) 2026 AxionOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.shade.axion;

import java.util.function.Consumer;

/**
 * Whether any part of the iOS style Quick Settings is on screen. The notifications and their
 * buttons go by this instead of the expansion state of the shade, which can lag behind when the
 * notification panel closes and Quick Settings opens right after it. Main thread only.
 */
public final class AxGlassQsShowing {
    private static boolean sShowing;
    private static Consumer<Boolean> sListener;

    private AxGlassQsShowing() {}

    public static void set(boolean showing) {
        if (sShowing == showing) return;
        sShowing = showing;
        final Consumer<Boolean> listener = sListener;
        if (listener != null) listener.accept(showing);
    }

    public static boolean isShowing() {
        return sShowing;
    }

    public static void setListener(Consumer<Boolean> listener) {
        sListener = listener;
    }
}
