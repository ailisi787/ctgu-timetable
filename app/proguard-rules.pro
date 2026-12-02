# Keep Gson reflection models used for shike-timetable JSON backup serialization/deserialization
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep class cn.ctgu.timetable.data.TimetableBackup { *; }
-keep class cn.ctgu.timetable.data.SnapshotRow { *; }
-keep class cn.ctgu.timetable.data.CourseRow { *; }
-keep class cn.ctgu.timetable.data.LocalChangeRow { *; }

# Keep ViewModel and WorkManager workers instantiated via reflection
-keep class cn.ctgu.timetable.school.SchoolViewModel { *; }
-keep class cn.ctgu.timetable.school.WeeklySyncWorker { *; }
