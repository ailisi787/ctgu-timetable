# Keep Gson reflection models used for shike-timetable JSON backup serialization/deserialization
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep class cn.ctgu.timetable.data.TimetableBackup { *; }
-keep class cn.ctgu.timetable.data.SnapshotRow { *; }
-keep class cn.ctgu.timetable.data.CourseRow { *; }
-keep class cn.ctgu.timetable.data.LocalChangeRow { *; }
# Keep Gson reflection model for locally stored Yuketang homework
-keep class cn.ctgu.timetable.HomeworkItem { *; }

# Keep ViewModel and WorkManager workers instantiated via reflection
-keep class cn.ctgu.timetable.school.SchoolViewModel { *; }
-keep class cn.ctgu.timetable.school.WeeklySyncWorker { *; }
-keep class cn.ctgu.timetable.school.SessionKeepAliveWorker { *; }
-keep class cn.ctgu.timetable.YuketangSyncWorker { *; }
-keep class cn.ctgu.timetable.CourseReminderWorker { *; }
