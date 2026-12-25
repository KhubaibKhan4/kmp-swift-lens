package io.github.swiftlens.idea;

import kotlin.jvm.functions.Function1;
import org.jetbrains.kotlin.analysis.api.KaSession;
import org.jetbrains.kotlin.analysis.api.session.KaSessionProvider;
import org.jetbrains.kotlin.psi.KtElement;

/**
 * Kotlin's {@code analyze(element) { }} for every supported IDE. In Kotlin code it is inlined, and what gets inlined
 * calls session methods that differ between 2025.x and 2026.2, so a plugin compiled against one fails on the other.
 * Java never inlines it, and this method itself is the same in all of them. Keep this file in Java.
 */
final class KotlinAnalysis {
    private KotlinAnalysis() {}

    static <R> R analyze(KtElement element, Function1<? super KaSession, ? extends R> action) {
        return KaSessionProvider.Companion.getInstance(element.getProject()).analyze(element, action);
    }
}
