package com.arecall.one.fallback;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.arecall.one.Apps;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 免 Root 本地撤回消息数据库（v6）：
 * - 未撤回候选消息/图片/文件仅保留 4 分钟临时观察期，超期后同步物理删除磁盘暂存文件与数据库行；
 * - 一旦检测到撤回，自动将暂存图片/文件移入永久私有目录 files/recalled/ 并优先合并同会话的媒体附件；
 * - 用户在界面删除任何撤回记录时，同步物理清理对应的私有媒体文件，零残留。
 */
public final class RecallDatabase extends SQLiteOpenHelper {
    private static final String NAME = "arecall_msgs.db";
    private static final int VERSION = 7;

    public static final int RECALL_NONE = 0;
    public static final int RECALL_SUSPECTED = 1;
    public static final int RECALL_CONFIRMED = 2;

    public static final String SRC_NOTIF = "notif";
    public static final String SRC_A11Y = "a11y";
    public static final String SRC_A11Y_IMG = "a11y_img";
    public static final String SRC_CHATLIST = "chatlist";
    public static final String SRC_FILE = "file";

    private static volatile long lastPruneMs = 0L;

    private final Context appCtx;

    public static final class Record {
        public final long id;
        public final String app;
        public final String chatName;
        public final String sender;
        public final String content;
        public final long msgTime;
        public final long ts;
        public final int recalled;
        public final long recalledTs;
        public final String source;
        public final String imagePath;
        public final String filePath;
        public final String fileName;
        public final String fileMime;
        public final String mediaHash;

        public Record(long id, String app, String chatName, String sender, String content,
                      long msgTime, long ts, int recalled, long recalledTs,
                      String source, String imagePath,
                      String filePath, String fileName, String fileMime, String mediaHash) {
            this.id = id;
            this.app = app;
            this.chatName = chatName == null ? "" : chatName;
            this.sender = sender == null ? "" : sender;
            this.content = content == null ? "" : content;
            this.msgTime = msgTime;
            this.ts = ts;
            this.recalled = recalled;
            this.recalledTs = recalledTs;
            this.source = source == null ? SRC_NOTIF : source;
            this.imagePath = imagePath;
            this.filePath = filePath;
            this.fileName = fileName == null ? "" : fileName;
            this.fileMime = fileMime == null ? "" : fileMime;
            this.mediaHash = mediaHash == null ? "" : mediaHash;
        }

        public boolean hasImage() {
            return imagePath != null && !imagePath.isEmpty();
        }

        public boolean hasFile() {
            return filePath != null && !filePath.isEmpty();
        }
    }

    public RecallDatabase(Context context) {
        super(context, NAME, null, VERSION);
        this.appCtx = context != null ? context.getApplicationContext() : null;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE messages ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "app TEXT NOT NULL,"
                + "chat_name TEXT DEFAULT '',"
                + "sender TEXT,"
                + "content TEXT NOT NULL,"
                + "msg_time INTEGER DEFAULT 0,"
                + "ts INTEGER NOT NULL,"
                + "recalled INTEGER DEFAULT 0,"
                + "recalled_ts INTEGER DEFAULT 0,"
                + "source TEXT DEFAULT 'notif',"
                + "image_path TEXT,"
                + "file_path TEXT,"
                + "file_name TEXT DEFAULT '',"
                + "file_mime TEXT DEFAULT '',"
                + "media_hash TEXT DEFAULT '',"
                + "UNIQUE(app, content, msg_time))");
        createIndexes(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion >= 3) {
            if (oldVersion < 4) {
                tryAddColumn(db, "chat_name", "TEXT DEFAULT ''");
                tryAddColumn(db, "recalled_ts", "INTEGER DEFAULT 0");
                tryAddColumn(db, "source", "TEXT DEFAULT 'notif'");
            }
            if (oldVersion < 5) {
                tryAddColumn(db, "file_path", "TEXT");
                tryAddColumn(db, "file_name", "TEXT DEFAULT ''");
                tryAddColumn(db, "file_mime", "TEXT DEFAULT ''");
                tryAddColumn(db, "media_hash", "TEXT DEFAULT ''");
            }
            if (oldVersion < 6) {
                // v6 清理旧版本遗留的所有未撤回冗余行
                try {
                    db.execSQL("DELETE FROM messages WHERE recalled=0");
                } catch (Throwable ignored) {
                }
            }
            if (oldVersion < 7) {
                // v7 清理旧版本因通知消失误判产生的“疑似撤回”(recalled=1) 记录及关联磁盘媒体
                try {
                    deleteMediaFilesWhere(db, "recalled=1", null);
                    db.execSQL("DELETE FROM messages WHERE recalled=1");
                } catch (Throwable ignored) {
                }
            }
            createIndexes(db);
            return;
        }
        db.execSQL("DROP TABLE IF EXISTS messages");
        onCreate(db);
    }

    private static void createIndexes(SQLiteDatabase db) {
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_app_ts ON messages(app, ts DESC)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_recalled_ts ON messages(recalled, ts DESC)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_hash ON messages(media_hash)");
        } catch (Throwable ignored) {
        }
    }

    private static void tryAddColumn(SQLiteDatabase db, String col, String def) {
        try {
            db.execSQL("ALTER TABLE messages ADD COLUMN " + col + " " + def);
        } catch (Throwable ignored) {
        }
    }

    private static boolean isImagePlaceholderText(String s) {
        if (s == null) return false;
        String t = s.trim();
        return "[图片]".equals(t) || "[表情]".equals(t) || "[动画表情]".equals(t)
                || "[视频]".equals(t) || "[闪照]".equals(t) || "[原图预览]".equals(t)
                || t.startsWith("[图片]");
    }

    public boolean insertMessage(String app, String chatName, String sender,
                                 String content, long msgTime, String imagePath, String source) {
        return insertMediaMessage(app, chatName, sender, content, msgTime,
                imagePath, null, null, null, null, source);
    }

    public boolean insertMediaMessage(String app, String chatName, String sender,
                                      String content, long msgTime,
                                      String imagePath, String filePath,
                                      String fileName, String fileMime,
                                      String mediaHash, String source) {
        if (app == null || content == null) return false;
        String cleanContent = content.trim();
        if (cleanContent.isEmpty()) return false;

        String normChat = RecallDetector.normalizeChatName(chatName);
        String displaySender = (sender == null || sender.trim().isEmpty())
                ? (normChat.isEmpty() ? Apps.label(app) : Apps.label(app) + " · " + normChat)
                : sender.trim();
        long now = System.currentTimeMillis();
        long effectiveTs = msgTime > 0 ? msgTime : now;
        String src = source == null ? SRC_NOTIF : source;
        String cleanFileName = fileName == null ? "" : fileName.trim();
        String cleanFileMime = fileMime == null ? "" : fileMime.trim();
        String cleanHash = mediaHash == null ? "" : mediaHash.trim();
        boolean hasNewImg = imagePath != null && !imagePath.isEmpty();
        boolean hasNewFile = filePath != null && !filePath.isEmpty();

        try {
            SQLiteDatabase db = getWritableDatabase();

            // 定期自动清理超过 4 分钟仍未撤回的候选记录及其物理文件
            if (now - lastPruneMs > 30_000L) {
                lastPruneMs = now;
                pruneExpiredInternal(db, StagingManager.STAGING_TTL_MS);
            }

            // 1) 按媒体指纹去重（10 分钟内同一张图或同一文件绝不重复落库，若重复产生新暂存文件则立刻删掉新副本）
            if (!cleanHash.isEmpty()) {
                long dupByHash = findIdByMediaHash(db, app, cleanHash, now - 10L * 60 * 1000);
                if (dupByHash > 0) {
                    if (hasNewImg) StagingManager.deletePhysicalFile(appCtx, imagePath);
                    if (hasNewFile) StagingManager.deletePhysicalFile(appCtx, filePath);
                    return false;
                }
            }

            // 2) 若本次插入是带真实图片路径的截图/缓存图，优先合并挂载到同应用最近 3 分钟内无图的 "[图片]" 占位行（甚至已撤回但缺图的行！）
            if (hasNewImg) {
                Record targetPlaceholder = findRecentUnattachedImageRow(db, app, normChat, now - 3L * 60 * 1000);
                if (targetPlaceholder != null) {
                    String finalImg = imagePath;
                    if (targetPlaceholder.recalled > 0) {
                        finalImg = StagingManager.promoteToVault(appCtx, imagePath);
                    }
                    enrichExisting(db, targetPlaceholder.id, normChat, finalImg, null, "", "image/jpeg", cleanHash);
                    return false;
                }
            }

            // 3) 反过来：若本次插入只是无图的 "[图片]" 文本占位，而 45 秒内同应用已经有带真实图片的记录，跳过无图占位防止覆盖真图！
            if (!hasNewImg && isImagePlaceholderText(cleanContent)) {
                Record existingImgRow = findRecentAttachedImageRow(db, app, normChat, now - 45_000L);
                if (existingImgRow != null) {
                    if (!normChat.isEmpty() && existingImgRow.chatName.isEmpty()) {
                        enrichExisting(db, existingImgRow.id, normChat, null, null, "", "", "");
                    }
                    return false;
                }
            }

            // 4) 精确时间戳查重
            if (msgTime > 0) {
                long existingId = findIdByExact(db, app, cleanContent, msgTime);
                if (existingId > 0) {
                    enrichExisting(db, existingId, normChat, imagePath, filePath, cleanFileName, cleanFileMime, cleanHash);
                    return false;
                }
            }

            // 5) 跨源短窗去重
            if (!hasNewImg) {
                long recentId = findRecentDuplicateId(db, app, normChat, cleanContent, now - 10L * 60 * 1000);
                if (recentId > 0) {
                    enrichExisting(db, recentId, normChat, null, filePath, cleanFileName, cleanFileMime, cleanHash);
                    return false;
                }
            }

            ContentValues v = new ContentValues();
            v.put("app", app);
            v.put("chat_name", normChat);
            v.put("sender", displaySender);
            v.put("content", cleanContent);
            long storedMsgTime = msgTime > 0 ? msgTime : effectiveTs;
            v.put("msg_time", storedMsgTime);
            v.put("ts", effectiveTs);
            v.put("recalled", RECALL_NONE);
            v.put("recalled_ts", 0L);
            v.put("source", src);
            if (hasNewImg) v.put("image_path", imagePath);
            if (hasNewFile) v.put("file_path", filePath);
            v.put("file_name", cleanFileName);
            v.put("file_mime", cleanFileMime);
            v.put("media_hash", cleanHash);

            long rowId = db.insertWithOnConflict("messages", null, v, SQLiteDatabase.CONFLICT_IGNORE);
            if (rowId == -1L) {
                if (hasNewImg) StagingManager.deletePhysicalFile(appCtx, imagePath);
                if (hasNewFile) StagingManager.deletePhysicalFile(appCtx, filePath);
                return false;
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private Record findRecentUnattachedImageRow(SQLiteDatabase db, String app, String normChat, long sinceTs) {
        Record r = null;
        if (normChat != null && !normChat.isEmpty()) {
            r = queryOne(db,
                    "app=? AND ts>=? AND (image_path IS NULL OR image_path='') AND (chat_name=? OR chat_name='') "
                            + "AND (content LIKE '[图片]%' OR content='[表情]' OR content='[动画表情]' OR content='[视频]' OR content='[闪照]')",
                    new String[]{app, String.valueOf(sinceTs), normChat});
        }
        if (r == null) {
            r = queryOne(db,
                    "app=? AND ts>=? AND (image_path IS NULL OR image_path='') "
                            + "AND (content LIKE '[图片]%' OR content='[表情]' OR content='[动画表情]' OR content='[视频]' OR content='[闪照]')",
                    new String[]{app, String.valueOf(sinceTs)});
        }
        return r;
    }

    private Record findRecentAttachedImageRow(SQLiteDatabase db, String app, String normChat, long sinceTs) {
        if (normChat != null && !normChat.isEmpty()) {
            Record r = queryOne(db,
                    "app=? AND ts>=? AND image_path IS NOT NULL AND image_path!='' AND (chat_name=? OR chat_name='')",
                    new String[]{app, String.valueOf(sinceTs), normChat});
            if (r != null) return r;
        }
        return queryOne(db,
                "app=? AND ts>=? AND image_path IS NOT NULL AND image_path!=''",
                new String[]{app, String.valueOf(sinceTs)});
    }

    /** 将记录升级为撤回状态，并自动把暂存区的图片/文件移入永久 recalled/ 保险箱！ */
    private Record promoteAndMarkRecalled(SQLiteDatabase db, Record rec, int targetLevel) {
        if (rec == null) return null;
        String img = rec.imagePath;
        String file = rec.filePath;
        String fName = rec.fileName;
        String fMime = rec.fileMime;

        // 如果命中的是一条空 "[图片]" 行，尝试从同会话最近 3 分钟已截到的未撤回真图行把图片吸收过来
        if ((img == null || img.isEmpty()) && isImagePlaceholderText(rec.content)) {
            Record donor = findRecentAttachedImageRow(db, rec.app, rec.chatName,
                    System.currentTimeMillis() - 3L * 60 * 1000);
            if (donor != null && donor.id != rec.id && donor.recalled == 0) {
                img = donor.imagePath;
                db.delete("messages", "_id=?", new String[]{String.valueOf(donor.id)});
            }
        }

        // 如果命中的是一条提及文件名的消息但尚未挂上 file_path：
        // 1) 先在数据库最近 5 分钟已暂存文件行里吸收匹配副本；
        // 2) 若仍未找到，则在撤回这一瞬间立即扫描本地与 SAF 目录做最后一次抢救备份！
        String effectiveFileName = (fName != null && !fName.isEmpty())
                ? fName : FileSaver.extractFileNameFromText(rec.content);
        if ((file == null || file.isEmpty()) && effectiveFileName != null && !effectiveFileName.isEmpty()) {
            fName = effectiveFileName;
            Record fileDonor = findRecentFileDonor(db, effectiveFileName,
                    System.currentTimeMillis() - 5L * 60 * 1000);
            if (fileDonor != null && fileDonor.id != rec.id) {
                file = fileDonor.filePath;
                if (fMime == null || fMime.isEmpty()) fMime = fileDonor.fileMime;
                if (fileDonor.recalled == 0) {
                    db.delete("messages", "_id=?", new String[]{String.valueOf(fileDonor.id)});
                }
            }
            if ((file == null || file.isEmpty()) && appCtx != null) {
                String[] rescued = FileBasedCapture.tryBackupFileByName(appCtx, rec.app, effectiveFileName);
                if (rescued != null) {
                    file = rescued[0];
                    if (fMime == null || fMime.isEmpty()) fMime = rescued[1];
                }
            }
            if (fMime == null || fMime.isEmpty()) fMime = FileSaver.guessMimeType(effectiveFileName);
        }

        String promotedImg = (img != null && !img.isEmpty()) ? StagingManager.promoteToVault(appCtx, img) : null;
        String promotedFile = (file != null && !file.isEmpty()) ? StagingManager.promoteToVault(appCtx, file) : null;

        long now = System.currentTimeMillis();
        ContentValues v = new ContentValues();
        v.put("recalled", targetLevel);
        if (targetLevel >= RECALL_CONFIRMED || rec.recalledTs == 0) {
            v.put("recalled_ts", now);
        }
        if (promotedImg != null) v.put("image_path", promotedImg);
        if (promotedFile != null) v.put("file_path", promotedFile);
        if (fName != null && !fName.isEmpty()) v.put("file_name", fName);
        if (fMime != null && !fMime.isEmpty()) v.put("file_mime", fMime);
        db.update("messages", v, "_id=?", new String[]{String.valueOf(rec.id)});

        return new Record(rec.id, rec.app, rec.chatName, rec.sender, rec.content,
                rec.msgTime, rec.ts, targetLevel, now, rec.source,
                promotedImg, promotedFile, fName, fMime, rec.mediaHash);
    }

    private Record findRecentFileDonor(SQLiteDatabase db, String fileName, long sinceTs) {
        if (fileName == null || fileName.isEmpty()) return null;
        Record r = queryOne(db,
                "ts>=? AND file_path IS NOT NULL AND file_path!='' AND (file_name=? OR content LIKE ?)",
                new String[]{String.valueOf(sinceTs), fileName, "%" + fileName + "%"});
        if (r != null) return r;
        int dot = fileName.lastIndexOf('.');
        if (dot > 1) {
            String stem = fileName.substring(0, dot);
            String ext = fileName.substring(dot);
            return queryOne(db,
                    "ts>=? AND file_path IS NOT NULL AND file_path!='' AND file_name LIKE ? AND file_name LIKE ?",
                    new String[]{String.valueOf(sinceTs), stem + "%", "%" + ext});
        }
        return null;
    }

    public boolean hasRecentMediaHash(String app, String mediaHash, long withinMs) {
        if (mediaHash == null || mediaHash.isEmpty()) return false;
        try {
            long cutoff = System.currentTimeMillis() - withinMs;
            return findIdByMediaHash(getReadableDatabase(), app, mediaHash, cutoff) > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void attachOrInsertBackedUpFile(String app, String fileName, String stagedPath,
                                           String fileMime, String fingerprint) {
        if (app == null || fileName == null || fileName.isEmpty() || stagedPath == null) return;
        long now = System.currentTimeMillis();
        long cutoff = now - 10L * 60 * 1000;
        try {
            SQLiteDatabase db = getWritableDatabase();
            if (fingerprint != null && !fingerprint.isEmpty()
                    && findIdByMediaHash(db, app, fingerprint, now - 15L * 60 * 1000) > 0) {
                StagingManager.deletePhysicalFile(appCtx, stagedPath);
                return;
            }
            Record matched = queryOne(db,
                    "ts>=? AND (file_path IS NULL OR file_path='') AND (file_name=? OR content LIKE ?)",
                    new String[]{String.valueOf(cutoff), fileName, "%" + fileName + "%"});
            if (matched != null) {
                String finalPath = matched.recalled > 0
                        ? StagingManager.promoteToVault(appCtx, stagedPath) : stagedPath;
                enrichExisting(db, matched.id, matched.chatName, null, finalPath, fileName, fileMime, fingerprint);
                return;
            }
            insertMediaMessage(app, "", Apps.label(app) + " · 文件",
                    "[文件] " + fileName, now, null, stagedPath, fileName, fileMime, fingerprint, SRC_FILE);
        } catch (Throwable ignored) {
        }
    }

    public Record findRecentBackedUpFile(String app, String fileName, long withinMs) {
        if (fileName == null || fileName.isEmpty()) return null;
        long cutoff = System.currentTimeMillis() - withinMs;
        try {
            SQLiteDatabase db = getReadableDatabase();
            Record rec = queryOne(db,
                    "app=? AND ts>=? AND file_path IS NOT NULL AND file_path!='' AND (file_name=? OR content LIKE ?)",
                    new String[]{app, String.valueOf(cutoff), fileName, "%" + fileName + "%"});
            if (rec != null) return rec;
            return queryOne(db,
                    "ts>=? AND file_path IS NOT NULL AND file_path!='' AND file_name=?",
                    new String[]{String.valueOf(cutoff), fileName});
        } catch (Throwable ignored) {
            return null;
        }
    }

    public Record markLatestMediaAsRecalled(String app, String chatHint, long windowMs) {
        if (app == null) return null;
        long cutoff = System.currentTimeMillis() - windowMs;
        String normChat = RecallDetector.normalizeChatName(chatHint);
        try {
            SQLiteDatabase db = getWritableDatabase();
            Record rec = null;
            if (!normChat.isEmpty()) {
                rec = queryOne(db,
                        "app=? AND recalled<? AND ts>=? AND ((image_path IS NOT NULL AND image_path!='') OR (file_path IS NOT NULL AND file_path!='')) AND (chat_name=? OR chat_name='' OR sender LIKE ?)",
                        new String[]{app, String.valueOf(RECALL_CONFIRMED), String.valueOf(cutoff),
                                normChat, "%" + normChat + "%"});
            }
            if (rec == null) {
                rec = queryOne(db,
                        "app=? AND recalled<? AND ts>=? AND ((image_path IS NOT NULL AND image_path!='') OR (file_path IS NOT NULL AND file_path!=''))",
                        new String[]{app, String.valueOf(RECALL_CONFIRMED), String.valueOf(cutoff)});
            }
            return promoteAndMarkRecalled(db, rec, RECALL_CONFIRMED);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public Record markConfirmedRecallByContent(String app, String chatName, String content) {
        if (app == null || content == null || content.trim().isEmpty()) return null;
        String cleanContent = content.trim();
        String normChat = RecallDetector.normalizeChatName(chatName);
        long cutoff = System.currentTimeMillis() - 15L * 60 * 1000;

        try {
            SQLiteDatabase db = getWritableDatabase();
            // 若内容是 [图片]，优先命中已有真实 image_path 的记录！
            if (isImagePlaceholderText(cleanContent)) {
                Record mediaRec = markLatestMediaAsRecalled(app, normChat, 4L * 60 * 1000);
                if (mediaRec != null) return mediaRec;
            }

            Record rec = null;
            if (!normChat.isEmpty()) {
                rec = queryOne(db,
                        "app=? AND content=? AND ts>=? AND (chat_name=? OR chat_name='' OR sender LIKE ?)",
                        new String[]{app, cleanContent, String.valueOf(cutoff), normChat, "%" + normChat + "%"});
            }
            if (rec == null) {
                rec = queryOne(db,
                        "app=? AND content=? AND ts>=?",
                        new String[]{app, cleanContent, String.valueOf(cutoff)});
            }
            if (rec == null) {
                long now = System.currentTimeMillis();
                String displaySender = normChat.isEmpty()
                        ? Apps.label(app) : Apps.label(app) + " · " + normChat;
                ContentValues v = new ContentValues();
                v.put("app", app);
                v.put("chat_name", normChat);
                v.put("sender", displaySender);
                v.put("content", cleanContent);
                v.put("msg_time", now);
                v.put("ts", now);
                v.put("recalled", RECALL_CONFIRMED);
                v.put("recalled_ts", now);
                v.put("source", SRC_A11Y);
                long id = db.insertWithOnConflict("messages", null, v, SQLiteDatabase.CONFLICT_IGNORE);
                if (id > 0) {
                    return new Record(id, app, normChat, displaySender, cleanContent,
                            now, now, RECALL_CONFIRMED, now, SRC_A11Y, null, null, "", "", "");
                }
                return null;
            }
            if (rec.recalled >= RECALL_CONFIRMED) return null;
            return promoteAndMarkRecalled(db, rec, RECALL_CONFIRMED);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public Record markLatestAsRecalled(String app, String chatHint, String actorHint,
                                       long windowMs, int targetLevel) {
        if (app == null) return null;
        long cutoff = System.currentTimeMillis() - windowMs;
        String normChat = RecallDetector.normalizeChatName(chatHint);
        String cleanActor = actorHint == null ? "" : actorHint.trim();

        try {
            SQLiteDatabase db = getWritableDatabase();
            Record rec = null;
            // 排序时在极近时间（同秒/几秒内）优先命中带真实图片/文件附件的记录，防止命中空占位行
            String order = "ts DESC, CASE WHEN (image_path IS NOT NULL AND image_path!='') OR (file_path IS NOT NULL AND file_path!='') THEN 1 ELSE 0 END DESC";

            if (!normChat.isEmpty() && !cleanActor.isEmpty()) {
                rec = queryOneOrder(db,
                        "app=? AND recalled<? AND ts>=? AND (chat_name=? OR sender LIKE ?) AND sender LIKE ?",
                        new String[]{app, String.valueOf(targetLevel), String.valueOf(cutoff),
                                normChat, "%" + normChat + "%", "%" + cleanActor + "%"}, order);
            }
            if (rec == null && !cleanActor.isEmpty()) {
                rec = queryOneOrder(db,
                        "app=? AND recalled<? AND ts>=? AND (sender LIKE ? OR chat_name=?)",
                        new String[]{app, String.valueOf(targetLevel), String.valueOf(cutoff),
                                "%" + cleanActor + "%", cleanActor}, order);
            }
            if (rec == null && !normChat.isEmpty() && !RecallDetector.isGenericTitle(normChat)) {
                rec = queryOneOrder(db,
                        "app=? AND recalled<? AND ts>=? AND (chat_name=? OR chat_name='' OR sender LIKE ?)",
                        new String[]{app, String.valueOf(targetLevel), String.valueOf(cutoff),
                                normChat, "%" + normChat + "%"}, order);
            }
            if (rec == null && targetLevel >= RECALL_CONFIRMED) {
                long shortCutoff = System.currentTimeMillis() - 2L * 60 * 1000;
                rec = queryOneOrder(db,
                        "app=? AND recalled<? AND ts>=?",
                        new String[]{app, String.valueOf(targetLevel), String.valueOf(shortCutoff)}, order);
            }

            if (rec == null) return null;
            return promoteAndMarkRecalled(db, rec, targetLevel);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public void markRecalledByTime(String app, String content, long msgTime) {
        if (content == null) return;
        try {
            SQLiteDatabase db = getWritableDatabase();
            Record rec;
            if (msgTime > 0) {
                rec = queryOne(db, "app=? AND content=? AND msg_time=? AND recalled=0",
                        new String[]{app, content, String.valueOf(msgTime)});
            } else {
                rec = queryOne(db, "app=? AND content=? AND recalled=0",
                        new String[]{app, content});
            }
            if (rec != null) {
                promoteAndMarkRecalled(db, rec, RECALL_SUSPECTED);
            }
        } catch (Throwable ignored) {
        }
    }

    public void markRecalled(String app, String content) {
        markRecalledByTime(app, content, 0L);
    }

    /**
     * 核心防膨胀机制：查找所有超过 maxAgeMs 且仍未被撤回（recalled=0）的记录，
     * 先物理删除它们在 cache/staging/ 下的图片与文件，再删除数据库行，并清理全部孤儿暂存文件！
     */
    public int pruneExpiredUnrecalled(long maxAgeMs) {
        try {
            return pruneExpiredInternal(getWritableDatabase(), maxAgeMs);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private int pruneExpiredInternal(SQLiteDatabase db, long maxAgeMs) {
        long cutoff = System.currentTimeMillis() - maxAgeMs;
        // 1. 先物理删除所有超期未撤回记录对应的磁盘暂存文件
        deleteMediaFilesWhere(db, "recalled=0 AND ts<?", new String[]{String.valueOf(cutoff)});
        int removed = db.delete("messages", "recalled=0 AND ts<?", new String[]{String.valueOf(cutoff)});

        // 2. 收集仍在观察期内的合法 staging 文件白名单，其余孤儿文件或超 20MB 配额文件一律物理清扫
        Set<String> activePaths = new HashSet<>();
        Cursor c = db.query("messages", new String[]{"image_path", "file_path"},
                "recalled=0", null, null, null, null);
        if (c != null) {
            try {
                while (c.moveToNext()) {
                    String ip = c.getString(0);
                    String fp = c.getString(1);
                    if (ip != null && !ip.isEmpty()) activePaths.add(ip);
                    if (fp != null && !fp.isEmpty()) activePaths.add(fp);
                }
            } finally {
                c.close();
            }
        }
        StagingManager.enforceStagingQuota(appCtx, activePaths);
        return removed;
    }

    private void deleteMediaFilesWhere(SQLiteDatabase db, String where, String[] args) {
        if (appCtx == null) return;
        Cursor c = db.query("messages", new String[]{"image_path", "file_path"},
                where, args, null, null, null);
        if (c == null) return;
        try {
            while (c.moveToNext()) {
                String ip = c.getString(0);
                String fp = c.getString(1);
                if (ip != null && !ip.isEmpty()) StagingManager.deletePhysicalFile(appCtx, ip);
                if (fp != null && !fp.isEmpty()) StagingManager.deletePhysicalFile(appCtx, fp);
            }
        } finally {
            c.close();
        }
    }

    private long findIdByMediaHash(SQLiteDatabase db, String app, String mediaHash, long sinceTs) {
        Cursor c = db.query("messages", new String[]{"_id"},
                "app=? AND media_hash=? AND ts>=?",
                new String[]{app, mediaHash, String.valueOf(sinceTs)},
                null, null, "ts DESC", "1");
        if (c == null) return -1L;
        try {
            return c.moveToFirst() ? c.getLong(0) : -1L;
        } finally {
            c.close();
        }
    }

    private long findIdByExact(SQLiteDatabase db, String app, String content, long msgTime) {
        Cursor c = db.query("messages", new String[]{"_id"},
                "app=? AND content=? AND msg_time=?",
                new String[]{app, content, String.valueOf(msgTime)},
                null, null, null, "1");
        if (c == null) return -1L;
        try {
            return c.moveToFirst() ? c.getLong(0) : -1L;
        } finally {
            c.close();
        }
    }

    private long findRecentDuplicateId(SQLiteDatabase db, String app, String chatName,
                                       String content, long sinceTs) {
        Cursor c;
        if (chatName != null && !chatName.isEmpty()) {
            c = db.query("messages", new String[]{"_id"},
                    "app=? AND content=? AND ts>=? AND (chat_name=? OR chat_name='')",
                    new String[]{app, content, String.valueOf(sinceTs), chatName},
                    null, null, "ts DESC", "1");
        } else {
            c = db.query("messages", new String[]{"_id"},
                    "app=? AND content=? AND ts>=?",
                    new String[]{app, content, String.valueOf(sinceTs)},
                    null, null, "ts DESC", "1");
        }
        if (c == null) return -1L;
        try {
            return c.moveToFirst() ? c.getLong(0) : -1L;
        } finally {
            c.close();
        }
    }

    private void enrichExisting(SQLiteDatabase db, long id, String chatName,
                                String imagePath, String filePath,
                                String fileName, String fileMime, String mediaHash) {
        ContentValues v = new ContentValues();
        if (imagePath != null && !imagePath.isEmpty()) v.put("image_path", imagePath);
        if (filePath != null && !filePath.isEmpty()) v.put("file_path", filePath);
        if (fileName != null && !fileName.isEmpty()) v.put("file_name", fileName);
        if (fileMime != null && !fileMime.isEmpty()) v.put("file_mime", fileMime);
        if (mediaHash != null && !mediaHash.isEmpty()) v.put("media_hash", mediaHash);
        if (chatName != null && !chatName.isEmpty()) {
            db.execSQL("UPDATE messages SET chat_name=? WHERE _id=? AND (chat_name IS NULL OR chat_name='')",
                    new Object[]{chatName, id});
        }
        if (v.size() > 0) {
            db.update("messages", v, "_id=?", new String[]{String.valueOf(id)});
        }
    }

    private Record queryOne(SQLiteDatabase db, String selection, String[] args) {
        return queryOneOrder(db, selection, args, "ts DESC");
    }

    private Record queryOneOrder(SQLiteDatabase db, String selection, String[] args, String orderBy) {
        Cursor c = db.query("messages", null, selection, args, null, null, orderBy, "1");
        if (c == null) return null;
        try {
            return c.moveToFirst() ? fromCursor(c) : null;
        } finally {
            c.close();
        }
    }

    public static Record fromCursor(Cursor c) {
        long id = c.getLong(c.getColumnIndexOrThrow("_id"));
        String app = getStringSafe(c, "app", "");
        String chatName = getStringSafe(c, "chat_name", "");
        String sender = getStringSafe(c, "sender", "");
        String content = getStringSafe(c, "content", "");
        long msgTime = getLongSafe(c, "msg_time", 0L);
        long ts = getLongSafe(c, "ts", 0L);
        int recalled = (int) getLongSafe(c, "recalled", 0L);
        long recalledTs = getLongSafe(c, "recalled_ts", 0L);
        String source = getStringSafe(c, "source", SRC_NOTIF);
        String imagePath = getStringSafe(c, "image_path", null);
        String filePath = getStringSafe(c, "file_path", null);
        String fileName = getStringSafe(c, "file_name", "");
        String fileMime = getStringSafe(c, "file_mime", "");
        String mediaHash = getStringSafe(c, "media_hash", "");
        return new Record(id, app, chatName, sender, content, msgTime, ts, recalled, recalledTs,
                source, imagePath, filePath, fileName, fileMime, mediaHash);
    }

    private static String getStringSafe(Cursor c, String col, String def) {
        int idx = c.getColumnIndex(col);
        if (idx < 0 || c.isNull(idx)) return def;
        return c.getString(idx);
    }

    private static long getLongSafe(Cursor c, String col, long def) {
        int idx = c.getColumnIndex(col);
        if (idx < 0 || c.isNull(idx)) return def;
        return c.getLong(idx);
    }

    public void insert(String app, String sender, String content, long msgTime) {
        insertMessage(app, "", sender, content, msgTime, null, SRC_NOTIF);
    }

    public void insert(String app, String sender, String content, long msgTime, String imagePath) {
        insertMessage(app, "", sender, content, msgTime, imagePath, SRC_NOTIF);
    }

    public void insert(String app, String sender, String content) {
        insertMessage(app, "", sender, content, 0L, null, SRC_NOTIF);
    }

    public Cursor queryAll() {
        return getReadableDatabase().query("messages", null, "recalled>=" + RECALL_CONFIRMED, null, null, null,
                "CASE WHEN recalled_ts>0 THEN recalled_ts ELSE ts END DESC");
    }

    public Cursor queryRecent(int limit) {
        return getReadableDatabase().query("messages", null, "recalled>=" + RECALL_CONFIRMED, null, null, null,
                "CASE WHEN recalled_ts>0 THEN recalled_ts ELSE ts END DESC",
                String.valueOf(limit));
    }

    public Cursor queryFiltered(String appGroup, boolean recalledOnly, String keyword) {
        return queryFiltered(appGroup, true, false, keyword);
    }

    public Cursor queryFiltered(String appGroup, boolean recalledOnly, boolean mediaOnly, String keyword) {
        StringBuilder where = new StringBuilder("recalled>=" + RECALL_CONFIRMED);
        List<String> args = new ArrayList<>();

        if (Apps.GROUP_WECHAT.equals(appGroup)) {
            where.append(" AND app=?");
            args.add(Apps.WECHAT);
        } else if (Apps.GROUP_QQ.equals(appGroup)) {
            where.append(" AND (app=? OR app=?)");
            args.add(Apps.QQ);
            args.add(Apps.TIM);
        } else if (Apps.GROUP_DOUYIN.equals(appGroup)) {
            where.append(" AND (app=? OR app=?)");
            args.add(Apps.DOUYIN);
            args.add(Apps.DUOSHAN);
        }

        if (mediaOnly) {
            where.append(" AND ((image_path IS NOT NULL AND image_path!='') OR (file_path IS NOT NULL AND file_path!=''))");
        }

        if (keyword != null && !keyword.trim().isEmpty()) {
            String like = "%" + keyword.trim() + "%";
            where.append(" AND (sender LIKE ? OR chat_name LIKE ? OR content LIKE ? OR file_name LIKE ?)");
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }

        String[] selArgs = args.isEmpty() ? null : args.toArray(new String[0]);
        return getReadableDatabase().query("messages", null, where.toString(), selArgs, null, null,
                "CASE WHEN recalled_ts>0 THEN recalled_ts ELSE ts END DESC");
    }

    public int[] getStats() {
        int recalled = 0;
        int recalledMedia = 0;
        try {
            Cursor c = getReadableDatabase().rawQuery(
                    "SELECT COUNT(*),"
                            + " SUM(CASE WHEN (image_path IS NOT NULL AND image_path!='') OR (file_path IS NOT NULL AND file_path!='') THEN 1 ELSE 0 END)"
                            + " FROM messages WHERE recalled>=" + RECALL_CONFIRMED, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        recalled = c.getInt(0);
                        recalledMedia = c.isNull(1) ? 0 : c.getInt(1);
                    }
                } finally {
                    c.close();
                }
            }
        } catch (Throwable ignored) {
        }
        return new int[]{recalled, recalled, recalledMedia};
    }

    /** 清空全部撤回记录，并同步物理删除所有私有已存图片与文件。 */
    public void clear() {
        try {
            SQLiteDatabase db = getWritableDatabase();
            deleteMediaFilesWhere(db, "recalled>0", null);
            db.delete("messages", "recalled>0", null);
        } catch (Throwable ignored) {
        }
    }

    /** 删除单条记录，同步物理删除对应图片/文件。 */
    public void delete(long id) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            String[] arg = new String[]{String.valueOf(id)};
            deleteMediaFilesWhere(db, "_id=?", arg);
            db.delete("messages", "_id=?", arg);
        } catch (Throwable ignored) {
        }
    }

    /** 批量删除记录，同步物理删除对应图片/文件。 */
    public int deleteMany(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return 0;
        int n = 0;
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                for (Long id : ids) {
                    String[] arg = new String[]{String.valueOf(id)};
                    deleteMediaFilesWhere(db, "_id=?", arg);
                    n += db.delete("messages", "_id=?", arg);
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        } catch (Throwable ignored) {
        }
        return n;
    }

    /** 清理指定时间戳之前的旧撤回记录，同步物理删除对应图片/文件。 */
    public int deleteOlderThan(long cutoffMillis) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            String[] arg = new String[]{String.valueOf(cutoffMillis)};
            deleteMediaFilesWhere(db, "recalled>0 AND ts<?", arg);
            return db.delete("messages", "recalled>0 AND ts<?", arg);
        } catch (Throwable ignored) {
            return 0;
        }
    }
}
