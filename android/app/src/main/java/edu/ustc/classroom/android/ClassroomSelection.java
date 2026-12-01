package edu.ustc.classroom.android;

final class ClassroomSelection {
    record Selection(String groupId, long lessonId) {
        static final Selection EMPTY = new Selection("", -1);
        Selection {
            if (groupId == null || lessonId < -1 || lessonId == 0 || groupId.isBlank() && lessonId != -1) {
                throw new IllegalArgumentException("课堂选择无效");
            }
        }
    }

    private final android.content.SharedPreferences preferences;

    ClassroomSelection(android.content.Context context) {
        preferences = context.getSharedPreferences("classroom-selection", android.content.Context.MODE_PRIVATE);
    }

    Selection load(String origin, String account) {
        String key = accountKey(origin, account);
        try {
            return new Selection(preferences.getString(key + ":group", ""), preferences.getLong(key + ":lesson", -1));
        } catch (IllegalArgumentException | ClassCastException invalid) {
            return Selection.EMPTY;
        }
    }

    void save(String origin, String account, String groupId, long lessonId) {
        var selected = new Selection(groupId, lessonId);
        String key = accountKey(origin, account);
        preferences.edit().putString(key + ":group", selected.groupId())
                .putLong(key + ":lesson", selected.lessonId()).apply();
    }

    static String accountKey(String origin, String account) {
        if (origin == null || origin.isBlank() || account == null || account.isBlank()) {
            throw new IllegalArgumentException("课堂选择必须属于明确账号与服务");
        }
        return origin.length() + ":" + origin + account;
    }
}
