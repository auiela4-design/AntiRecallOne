using System;
using System.Collections.Generic;
using System.IO;
using AntiRecallOnePC;

class UnitTests
{
    private static int _passed = 0;
    private static int _failed = 0;

    static void Assert(bool cond, string name)
    {
        if (cond)
        {
            _passed++;
            Console.WriteLine("[PASS] " + name);
        }
        else
        {
            _failed++;
            Console.WriteLine("[FAIL] " + name);
        }
    }

    static int Main()
    {
        // 1. Recall detection & conversational false-positive rejection
        Assert(RecallDetector.IsRecallNotice("\"张三\" 撤回了一条消息"), "WeChat recall notice detection");
        Assert(RecallDetector.IsRecallNotice("\"张三\"撤回了一条消息"), "WeChat no-space recall notice detection");
        Assert(RecallDetector.IsRecallNotice("你撤回了一条消息 重新编辑"), "WeChat self recall with Re-edit");
        Assert(RecallDetector.IsRecallNotice("对方撤回了一条消息"), "Douyin/QQ recall notice detection");
        Assert(RecallDetector.IsRecallNotice("群主撤回了成员\"小李\"的一条消息"), "Group admin recall notice detection");
        Assert(!RecallDetector.IsRecallNotice("今天晚上一起吃饭吗"), "Normal text is not recall notice");
        Assert(!RecallDetector.IsRecallNotice("刚才谁撤回了一条消息啊？"), "Conversational mention with question mark rejected");
        Assert(!RecallDetector.IsRecallNotice("他撤回了一条消息哈哈哈"), "Conversational trailing text rejected");
        Assert(!RecallDetector.IsRecallNotice("我测试一下撤回了一条消息"), "Conversational test mention rejected");
        Assert(RecallDetector.IsSelfRecallNotice("你撤回了一条消息 重新编辑"), "Self recall detection");
        Assert(!RecallDetector.IsSelfRecallNotice("\"李四\" 撤回了一条消息"), "Other user recall is not self recall");
        Assert(RecallDetector.ExtractRecallActor("\"王五\" 撤回了一条消息") == "王五", "Extract recall actor");

        // 1b. Timestamp & UI chrome filtering
        Assert(RecallDetector.IsUiNoiseOrTimestamp("14:20"), "Time HH:mm filtered");
        Assert(RecallDetector.IsUiNoiseOrTimestamp("昨天 09:30"), "Yesterday time filtered");
        Assert(RecallDetector.IsUiNoiseOrTimestamp("查看更多消息"), "UI chrome filtered");
        Assert(!RecallDetector.IsUiNoiseOrTimestamp("下午 2 点开会"), "Real message with time word kept");

        // 1c. RecallSnapshotDiffer: chat switch guard, scroll-up guard, and exact positional replacement
        WindowSnapshot snapChatA = RecallSnapshotDiffer.BuildSnapshot("wechat", "张三", new List<string> { "14:20", "你好", "今天去哪吃", "好的" });
        WindowSnapshot snapChatB = RecallSnapshotDiffer.BuildSnapshot("wechat", "李四", new List<string> { "对方撤回了一条消息", "收到", "明天见" });
        Assert(RecallSnapshotDiffer.DetectRecalls(snapChatA, snapChatB, false).Count == 0, "Chat switch to history with old recall triggers 0 false positives");

        WindowSnapshot snapBeforeScroll = RecallSnapshotDiffer.BuildSnapshot("wechat", "张三", new List<string> { "消息3", "消息4", "消息5", "消息6" });
        WindowSnapshot snapAfterScrollUp = RecallSnapshotDiffer.BuildSnapshot("wechat", "张三", new List<string> { "对方撤回了一条消息", "消息2", "消息3", "消息4" });
        Assert(RecallSnapshotDiffer.DetectRecalls(snapBeforeScroll, snapAfterScrollUp, false).Count == 0, "Scroll up into old recall triggers 0 false positives");

        WindowSnapshot snapBeforeReal = RecallSnapshotDiffer.BuildSnapshot("wechat", "张三", new List<string> { "旧消息0", "你好", "机密密码123", "收到" });
        WindowSnapshot snapAfterReal = RecallSnapshotDiffer.BuildSnapshot("wechat", "张三", new List<string> { "你好", "\"张三\" 撤回了一条消息", "收到" });
        List<DetectedRecallEvent> realEvents = RecallSnapshotDiffer.DetectRecalls(snapBeforeReal, snapAfterReal, false);
        Assert(realEvents.Count == 1 && realEvents[0].VanishedContent == "机密密码123", "Positional diff extracts exact replaced middle bubble");

        // 2. Douyin comment noise filter
        Assert(RecallDetector.IsDouyinCommentNoise("善语结善缘，恶言伤人心"), "Douyin comment noise filtered");
        Assert(!RecallDetector.IsDouyinCommentNoise("这是正常的私信内容"), "Normal Douyin DM allowed");

        // 3. Filename extraction with spaces, Chinese & parentheses, ignoring URLs
        Assert(RecallDetector.ExtractFilename("[文件] 2026年 报价单 (最终版).pdf") == "2026年 报价单 (最终版).pdf",
            "Extract filename with spaces and parentheses");
        Assert(RecallDetector.ExtractFilename("请访问 https://example.com/test.pdf 查看") == "",
            "URL ignored during filename extraction");

        // 4. WeChat .dat single-byte XOR image decoder (JPEG + PNG)
        byte keyJpg = 0x5A;
        byte[] fakeJpg = new byte[] { 0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01 };
        byte[] encJpg = new byte[fakeJpg.Length];
        for (int i = 0; i < fakeJpg.Length; i++) encJpg[i] = (byte)(fakeJpg[i] ^ keyJpg);
        byte[] decJpg;
        string extJpg;
        bool okJpg = WeChatDatDecoder.TryDecode(encJpg, out decJpg, out extJpg);
        Assert(okJpg && extJpg == ".jpg" && decJpg[0] == 0xFF && decJpg[1] == 0xD8, "WeChat .dat XOR JPEG decode");

        byte keyPng = 0x33;
        byte[] fakePng = new byte[] { 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D };
        byte[] encPng = new byte[fakePng.Length];
        for (int i = 0; i < fakePng.Length; i++) encPng[i] = (byte)(fakePng[i] ^ keyPng);
        byte[] decPng;
        string extPng;
        bool okPng = WeChatDatDecoder.TryDecode(encPng, out decPng, out extPng);
        Assert(okPng && extPng == ".png" && decPng[0] == 0x89 && decPng[1] == 0x50, "WeChat .dat XOR PNG decode");

        // 5. StorageManager: staging -> recall promotion -> physical delete
        string tmpRoot = Path.Combine(Path.GetTempPath(), "AntiRecallOnePC_UT_" + Guid.NewGuid().ToString("N"));
        try
        {
            StorageManager sm = new StorageManager(tmpRoot);
            StagedMessage stagedImg = sm.StageMediaCandidate("wechat", "image", "secret_photo.jpg", fakeJpg, null);
            Assert(stagedImg != null && File.Exists(stagedImg.StagedFilePath), "Stage image candidate to private staging dir");
            Assert(sm.GetRecords("all", false, "").Count == 0, "Staged non-recalled item is NOT shown in recalled-only list");

            RecallRecord rec = sm.PromoteRecall("wechat", "测试群", "\"小王\" 撤回了一条消息", "[图片]", "小王", "ui_diff");
            Assert(rec != null && rec.MediaKind == "image" && File.Exists(rec.MediaPath), "Recall promotes staged image to vault");
            Assert(!File.Exists(stagedImg.StagedFilePath), "Original staging file removed after promotion");
            Assert(sm.GetRecords("wechat", true, "").Count == 1, "Recalled image appears under WeChat + mediaOnly filter");

            bool deleted = sm.DeleteRecord(rec.Id);
            Assert(deleted && !File.Exists(rec.MediaPath), "Delete record physically deletes vault media file");
        }
        finally
        {
            try { if (Directory.Exists(tmpRoot)) Directory.Delete(tmpRoot, true); } catch { }
        }

        // 6. PatchEngine: FuzzyByteMatcher wildcards, version ranges, end-to-end backup -> patch -> idempotency -> restore
        byte[] sampleBin = new byte[] { 0x00, 0x72, 0x89, 0x86, 0x11, 0x22, 0x33, 0x44, 0x4C, 0x89, 0xAD, 0x08, 0x02, 0x00, 0x00, 0x4C, 0x8D, 0x05, 0x99 };
        int[] patSearch = new int[] { 72, 137, 134, 63, 63, 63, 63, 76, 137, 173, 8, 2, 0, 0, 76, 141, 5 };
        int[] patReplace = new int[] { 72, 41, 134, 63, 63, 63, 63, 76, 137, 173, 8, 2, 0, 0, 76, 141, 5 };
        // Patch offset 1..17: 0x48=72, 0x89=137, 0x86=134
        sampleBin[1] = 72; sampleBin[2] = 137; sampleBin[3] = 134;
        List<int> fuzzyHits = FuzzyByteMatcher.MatchAll(sampleBin, patSearch);
        Assert(fuzzyHits.Count == 1 && fuzzyHits[0] == 1, "FuzzyByteMatcher matches 0x3F wildcard pattern at exact offset");
        int changed = FuzzyByteMatcher.ApplyReplaceAt(sampleBin, 1, patReplace);
        Assert(changed == 1 && sampleBin[2] == 41 && sampleBin[4] == 0x11 && sampleBin[7] == 0x44,
            "FuzzyByteMatcher replaces target byte while preserving 0x3F wildcard bytes");

        Assert(PatchEngine.IsVersionInRange("4.1.12.5", "4.1.12.0", ""), "Weixin 4.1.12.5 matches open-ended 4.1.12.0+ rule");
        Assert(PatchEngine.IsVersionInRange("9.9.37-54395", "9.8.0.24540", ""), "QQNT 9.9.37-54395 matches 9.8.0.24540+ rule");
        Assert(!PatchEngine.IsVersionInRange("4.0.1.0", "4.1.12.0", ""), "Older version rejected by range check");

        string tmpPatchRoot = Path.Combine(Path.GetTempPath(), "AntiRecallOnePC_PatchUT_" + Guid.NewGuid().ToString("N"));
        try
        {
            string fakeInstall = Path.Combine(tmpPatchRoot, "Weixin");
            string verDir = Path.Combine(fakeInstall, "4.1.12.5");
            Directory.CreateDirectory(verDir);
            string fakeDll = Path.Combine(verDir, "Weixin.dll");
            byte[] origDll = new byte[] { 0x90, 72, 137, 134, 0xAA, 0xBB, 0xCC, 0xDD, 76, 137, 173, 8, 2, 0, 0, 76, 141, 5, 0xC3 };
            File.WriteAllBytes(fakeDll, origDll);

            PatchEngine pe = new PatchEngine(Path.Combine(tmpPatchRoot, "data"));
            string realPatchJsonPath = Path.Combine(Directory.GetCurrentDirectory(), "data", "patch.json");
            if (!File.Exists(realPatchJsonPath))
            {
                realPatchJsonPath = Path.Combine(Directory.GetCurrentDirectory(), "pc", "data", "patch.json");
            }
            pe.LoadFromJsonString(File.ReadAllText(realPatchJsonPath));

            PatchInspectResult ins1 = pe.Inspect("Weixin", fakeInstall);
            Assert(ins1.TargetExists && ins1.DetectedVersion == "4.1.12.5" && ins1.AvailableCategories.Contains("防撤回"),
                "PatchEngine resolves versioned Weixin.dll and matches patch.json rule");

            HashSet<string> cats = new HashSet<string> { "防撤回" };
            PatchApplyResult apply1 = pe.ApplyPatch("Weixin", fakeInstall, cats);
            Assert(apply1.Success && apply1.TotalPatchedOffsets == 1 && File.Exists(fakeDll + ".aro.bak"),
                "PatchEngine applies patch and creates pristine .aro.bak backup");
            byte[] patchedBytes = File.ReadAllBytes(fakeDll);
            Assert(patchedBytes[2] == 41 && patchedBytes[4] == 0xAA, "Patched Weixin.dll has exact expected byte diff");

            PatchApplyResult apply2 = pe.ApplyPatch("Weixin", fakeInstall, cats);
            Assert(apply2.Success && apply2.TotalPatchedOffsets == 0, "PatchEngine re-apply is safely idempotent");

            PatchApplyResult restore1 = pe.RestoreBackup("Weixin", fakeInstall);
            Assert(restore1.Success && !File.Exists(fakeDll + ".aro.bak") && File.ReadAllBytes(fakeDll)[2] == 137,
                "PatchEngine restores exact original binary and removes backup");
        }
        finally
        {
            try { if (Directory.Exists(tmpPatchRoot)) Directory.Delete(tmpPatchRoot, true); } catch { }
        }

        Console.WriteLine(string.Format("Summary: {0} passed, {1} failed", _passed, _failed));
        return _failed == 0 ? 0 : 1;
    }
}
