package edu.ustc.classroom.android;

import static org.junit.Assert.*;
import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;

public class ClassroomSelectionDeviceTest {
    @Test public void accountSelectionSurvivesStoreRecreationWithoutLeakingAcrossAccountsOrServices() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String account = "selection-" + java.util.UUID.randomUUID();
        String origin = "http://10.0.2.2:8080";
        var saved = new ClassroomSelection(context);
        saved.save(origin, account, "group-a", 81);
        var restored = new ClassroomSelection(context);
        assertEquals(new ClassroomSelection.Selection("group-a", 81), restored.load(origin, account));
        assertEquals(ClassroomSelection.Selection.EMPTY, restored.load(origin, account + "-other"));
        assertEquals(ClassroomSelection.Selection.EMPTY, restored.load("https://another.example", account));
        restored.save(origin, account, "group-b", -1);
        assertEquals(new ClassroomSelection.Selection("group-b", -1), new ClassroomSelection(context).load(origin, account));
        restored.save(origin, account, "", -1);
        assertEquals(ClassroomSelection.Selection.EMPTY, restored.load(origin, account));
    }

    @Test public void malformedStoredValuesFallBackToAnUnselectedClassroom() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String account = "malformed-" + java.util.UUID.randomUUID();
        String origin = "http://10.0.2.2:8080";
        String key = ClassroomSelection.accountKey(origin, account);
        var preferences = context.getSharedPreferences("classroom-selection", Context.MODE_PRIVATE);
        preferences.edit().putString(key + ":group", "").putLong(key + ":lesson", 4).commit();
        assertEquals(ClassroomSelection.Selection.EMPTY, new ClassroomSelection(context).load(origin, account));
        preferences.edit().putString(key + ":lesson", "corrupted").commit();
        assertEquals(ClassroomSelection.Selection.EMPTY, new ClassroomSelection(context).load(origin, account));
        preferences.edit().remove(key + ":group").remove(key + ":lesson").commit();
    }
}
