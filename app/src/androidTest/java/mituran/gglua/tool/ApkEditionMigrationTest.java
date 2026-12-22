package mituran.gglua.tool;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

public class ApkEditionMigrationTest {
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final String name = "test-cards-" + java.util.UUID.randomUUID();
    private final SharedPreferences prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE);

    @After public void cleanup() { app.deleteSharedPreferences(name); }

    @Test public void reviewUpgradeRestoresToolsAndKeepsOtherChoices() {
        prefs.edit().putString("review_cards_order", "[\"card4\",\"card2\"]")
                .putString("review_cards_visible", "[\"card4\"]").commit();
        SettingsActivity.migrateReviewCards(prefs);
        SettingsActivity.migrateReviewCards(prefs);
        assertEquals("[\"card4\",\"card2\",\"card3\"]", prefs.getString("home_cards_order", null));
        assertEquals("[\"card4\",\"card3\"]", prefs.getString("home_cards_visible", null));
        assertFalse(prefs.contains("review_cards_visible"));
    }

    @Test public void explicitFullEditionChoiceIsPreserved() {
        prefs.edit().putString("review_cards_visible", "[\"card4\"]")
                .putString("home_cards_visible", "[]").commit();
        SettingsActivity.migrateReviewCards(prefs);
        assertEquals("[]", prefs.getString("home_cards_visible", null));
    }
}
