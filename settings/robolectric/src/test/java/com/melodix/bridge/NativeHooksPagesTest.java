package com.melodix.bridge;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The category rows that the main Paramètres list shows for the Melodix settings, and the pages they open.
 * The shell reads the rows (settingsPages) and calls openSettingsPage with the name found in each address; a name that
 * pageClass does not know opens nothing, so every row must carry a known name.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NativeHooksPagesTest {
    /** The address form that the shell's tap handler recognises (see native_ui_shell.js). */
    private static final Pattern SHELL_URI = Pattern.compile("^spotify:settings:melodix-page-([a-z]+)$");

    @Test public void everyCategoryRowHasAnAddressTheShellReadsAndAPageThatOpens() throws Exception {
        JSONArray rows = new JSONArray(NativeHooks.settingsPages());
        assertTrue("the list holds every category", rows.length() >= 7);
        Set<String> pages = new HashSet<String>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            Matcher m = SHELL_URI.matcher(row.getString("uri"));
            assertTrue("address " + row.getString("uri"), m.matches());
            assertNotNull("page '" + m.group(1) + "' of '" + row.getString("title") + "' is known", NativeHooks.pageClass(m.group(1)));
            assertTrue("a title", row.getString("title").length() > 0);
            assertTrue("a section", row.getString("section").length() > 0);
            assertTrue("a description", row.getString("subtitle").length() > 0);
            assertEquals("Ouvrir", row.getString("settingValue"));
            assertTrue("each page appears once", pages.add(m.group(1)));
        }
    }

    @Test public void theCategoriesFollowTheHub() throws Exception {
        JSONArray rows = new JSONArray(NativeHooks.settingsPages());
        StringBuilder titles = new StringBuilder();
        for (int i = 0; i < rows.length(); i++) titles.append(rows.getJSONObject(i).getString("title")).append('|');
        for (String expected : new String[]{"Apparence", "Interface", "Lecture", "Bibliothèque", "Notifications", "Stockage et diagnostic", "Tous les réglages Melodix"}) {
            assertTrue(expected + " is listed", titles.indexOf(expected + "|") >= 0);
        }
    }

    @Test public void aNameThatIsNotAKnownPageOpensNothing() {
        for (String name : new String[]{null, "", "unknown", "Apparence", "APPEARANCE", "appearance ", "../x", "com.melodix.settings.ui.AppearanceActivity"}) {
            assertNull("'" + name + "' is refused", NativeHooks.pageClass(name));
        }
    }

    @Test public void everyKnownNameMapsToAPage() {
        for (String name : new String[]{"hub", "appearance", "interface", "playback", "library", "notifications", "storage", "account"}) {
            assertNotNull(name, NativeHooks.pageClass(name));
        }
    }

    @Test public void openingAPageWithoutAContextOrWithAnUnknownNameDoesNothing() {
        NativeHooks.openSettingsPage(null, "appearance");
        NativeHooks.openSettingsPage(null, null);
        NativeHooks.openSettingsPage(org.robolectric.RuntimeEnvironment.getApplication(), "unknown");
    }
}
