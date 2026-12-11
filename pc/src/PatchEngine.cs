using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;
using Microsoft.Win32;

namespace AntiRecallOnePC
{
    public class PatchBag
    {
        public Dictionary<string, PatchAppInfo> Apps { get; set; }
        public string LatestVersion { get; set; }
        public string Notice { get; set; }
        public long PatchVersion { get; set; }
    }

    public class PatchAppInfo
    {
        public string Name { get; set; }
        public Dictionary<string, PatchFileTargetInfo> FileTargetInfos { get; set; }
        public Dictionary<string, List<PatchCommonModifyInfo>> FileCommonModifyInfos { get; set; }
    }

    public class PatchFileTargetInfo
    {
        public string Name { get; set; }
        public string RelativePath { get; set; }
        public string Memo { get; set; }
        public string StartVersion { get; set; }
        public string EndVersion { get; set; }
        public string RelativePathForVersion { get; set; }
    }

    public class PatchCommonModifyInfo
    {
        public string Name { get; set; }
        public string StartVersion { get; set; }
        public string EndVersion { get; set; }
        public List<PatchReplacePattern> ReplacePatterns { get; set; }
    }

    public class PatchReplacePattern
    {
        public int[] Search { get; set; }
        public int[] Replace { get; set; }
        public string Category { get; set; }
        public string Tips { get; set; }
    }

    public class PatchInspectResult
    {
        public string AppKey { get; set; }           // "Weixin", "Wechat", "QQNT"
        public string InstallDir { get; set; }
        public string TargetFilePath { get; set; }
        public string BackupFilePath { get; set; }
        public string DetectedVersion { get; set; }
        public bool TargetExists { get; set; }
        public bool BackupExists { get; set; }
        public bool IsProcessRunning { get; set; }
        public List<string> AvailableCategories { get; set; }
        public List<string> AlreadyPatchedCategories { get; set; }
        public List<PatchReplacePattern> MatchedPatterns { get; set; }
        public string StatusMessage { get; set; }

        public PatchInspectResult()
        {
            AvailableCategories = new List<string>();
            AlreadyPatchedCategories = new List<string>();
            MatchedPatterns = new List<PatchReplacePattern>();
        }
    }

    public class PatchApplyResult
    {
        public bool Success { get; set; }
        public string Message { get; set; }
        public List<string> Logs { get; set; }
        public int TotalPatchedOffsets { get; set; }

        public PatchApplyResult()
        {
            Logs = new List<string>();
        }
    }

    /// <summary>
    /// Wildcard byte matcher compatible with RevokeMsgPatcher patch.json (0x3F / 63 = wildcard).
    /// </summary>
    public static class FuzzyByteMatcher
    {
        public const byte Wildcard = 0x3F; // 63 ('?')

        public static List<int> MatchAll(byte[] content, int[] pattern)
        {
            List<int> matches = new List<int>();
            if (content == null || pattern == null || pattern.Length == 0 || content.Length < pattern.Length)
            {
                return matches;
            }

            int pLen = pattern.Length;
            int limit = content.Length - pLen;

            // Find first non-wildcard anchor byte to speed up scanning large DLLs (50-150 MB)
            int anchorIdx = -1;
            byte anchorByte = 0;
            for (int i = 0; i < pLen; i++)
            {
                if (pattern[i] != Wildcard)
                {
                    anchorIdx = i;
                    anchorByte = (byte)pattern[i];
                    break;
                }
            }

            if (anchorIdx < 0) return matches; // all wildcards not allowed

            for (int i = 0; i <= limit; i++)
            {
                if (content[i + anchorIdx] != anchorByte) continue;

                bool ok = true;
                for (int j = 0; j < pLen; j++)
                {
                    int pb = pattern[j];
                    if (pb != Wildcard && content[i + j] != (byte)pb)
                    {
                        ok = false;
                        break;
                    }
                }
                if (ok)
                {
                    matches.Add(i);
                }
            }
            return matches;
        }

        public static int ApplyReplaceAt(byte[] content, int offset, int[] replacePattern)
        {
            int changed = 0;
            for (int j = 0; j < replacePattern.Length; j++)
            {
                int rb = replacePattern[j];
                if (rb == Wildcard) continue; // 0x3F means preserve original byte
                byte newVal = (byte)rb;
                if (content[offset + j] != newVal)
                {
                    content[offset + j] = newVal;
                    changed++;
                }
            }
            return changed;
        }
    }

    public class PatchEngine
    {
        public static readonly string[] RemotePatchUrls = new string[]
        {
            "https://raw.githubusercontent.com/huiyadanli/RevokeMsgPatcher/master/RevokeMsgPatcher.Assistant/Data/2.2/patch.json",
            "https://cdn.jsdelivr.net/gh/huiyadanli/RevokeMsgPatcher@master/RevokeMsgPatcher.Assistant/Data/2.2/patch.json"
        };

        private readonly string _localPatchPath;
        private readonly JavaScriptSerializer _json = new JavaScriptSerializer { MaxJsonLength = 32 * 1024 * 1024 };
        private PatchBag _bag;

        public PatchBag CurrentBag { get { return _bag; } }

        public PatchEngine(string dataDir)
        {
            if (string.IsNullOrWhiteSpace(dataDir))
            {
                string localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
                dataDir = Path.Combine(localAppData, "AntiRecallOnePC", "data");
            }
            Directory.CreateDirectory(dataDir);
            _localPatchPath = Path.Combine(dataDir, "patch.json");
            LoadBestPatchJson();
        }

        public void LoadBestPatchJson()
        {
            string jsonText = null;
            if (File.Exists(_localPatchPath))
            {
                try { jsonText = File.ReadAllText(_localPatchPath, Encoding.UTF8); } catch { }
            }
            if (string.IsNullOrWhiteSpace(jsonText))
            {
                jsonText = ReadEmbeddedPatchJson();
            }
            if (!string.IsNullOrWhiteSpace(jsonText))
            {
                try { _bag = _json.Deserialize<PatchBag>(jsonText); } catch { }
            }
        }

        public void LoadFromJsonString(string jsonText)
        {
            _bag = _json.Deserialize<PatchBag>(jsonText);
        }

        private static string ReadEmbeddedPatchJson()
        {
            try
            {
                Assembly asm = Assembly.GetExecutingAssembly();
                string[] names = asm.GetManifestResourceNames();
                for (int i = 0; i < names.Length; i++)
                {
                    if (names[i].EndsWith("patch.json", StringComparison.OrdinalIgnoreCase))
                    {
                        using (Stream s = asm.GetManifestResourceStream(names[i]))
                        using (StreamReader sr = new StreamReader(s, Encoding.UTF8))
                        {
                            return sr.ReadToEnd();
                        }
                    }
                }
            }
            catch { }
            return null;
        }

        public bool TrySyncRemotePatchJson(out string message)
        {
            message = "";
            try { ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072; } catch { }

            for (int i = 0; i < RemotePatchUrls.Length; i++)
            {
                string url = RemotePatchUrls[i];
                try
                {
                    HttpWebRequest req = (HttpWebRequest)WebRequest.Create(url);
                    req.UserAgent = "AntiRecallOnePC/2.0";
                    req.Timeout = 10000;
                    using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse())
                    using (StreamReader sr = new StreamReader(resp.GetResponseStream(), Encoding.UTF8))
                    {
                        string text = sr.ReadToEnd();
                        PatchBag parsed = _json.Deserialize<PatchBag>(text);
                        if (parsed != null && parsed.Apps != null && parsed.Apps.Count > 0)
                        {
                            File.WriteAllText(_localPatchPath, text, Encoding.UTF8);
                            _bag = parsed;
                            message = string.Format("同步成功！规则版本: {0}（来源: {1}）", parsed.PatchVersion, i == 0 ? "GitHub" : "jsDelivr 镜像");
                            return true;
                        }
                    }
                }
                catch (Exception ex)
                {
                    message = "拉取失败: " + ex.Message;
                }
            }
            return false;
        }

        public static string AutoDetectInstallDir(string appKey)
        {
            if (appKey == "Weixin")
            {
                string p = ReadRegPath(Registry.CurrentUser, @"Software\Tencent\Weixin", "InstallPath");
                if (IsValidDir(p)) return p;
                p = ReadRegPath(Registry.LocalMachine, @"SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\Weixin", "InstallLocation");
                if (IsValidDir(p)) return p;
                return FirstExistingDir(new string[] {
                    @"C:\Program Files\Tencent\Weixin",
                    @"D:\Program Files\Tencent\Weixin",
                    @"C:\Program Files (x86)\Tencent\Weixin"
                });
            }
            if (appKey == "Wechat")
            {
                string p = ReadRegPath(Registry.CurrentUser, @"Software\Tencent\WeChat", "InstallPath");
                if (IsValidDir(p)) return p;
                p = ReadRegPath(Registry.LocalMachine, @"SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\WeChat", "InstallLocation");
                if (IsValidDir(p)) return p;
                return FirstExistingDir(new string[] {
                    @"C:\Program Files\Tencent\WeChat",
                    @"C:\Program Files (x86)\Tencent\WeChat",
                    @"D:\Program Files\Tencent\WeChat",
                    @"D:\Program Files (x86)\Tencent\WeChat"
                });
            }
            if (appKey == "QQNT")
            {
                string p = ReadRegPath(Registry.LocalMachine, @"SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\QQ", "UninstallString");
                if (!string.IsNullOrEmpty(p))
                {
                    string dir = Path.GetDirectoryName(p.Trim('"'));
                    if (IsValidDir(dir)) return dir;
                }
                p = ReadRegPath(Registry.LocalMachine, @"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\QQ", "UninstallString");
                if (!string.IsNullOrEmpty(p))
                {
                    string dir = Path.GetDirectoryName(p.Trim('"'));
                    if (IsValidDir(dir)) return dir;
                }
                return FirstExistingDir(new string[] {
                    @"C:\Program Files\Tencent\QQNT",
                    @"D:\Program Files\Tencent\QQNT",
                    @"C:\Program Files (x86)\Tencent\QQNT"
                });
            }
            return "";
        }

        private static string ReadRegPath(RegistryKey root, string subKey, string valueName)
        {
            try
            {
                using (RegistryKey k = root.OpenSubKey(subKey))
                {
                    if (k != null)
                    {
                        object v = k.GetValue(valueName);
                        if (v != null) return v.ToString().Trim().Trim('"');
                    }
                }
            }
            catch { }
            return "";
        }

        private static bool IsValidDir(string path)
        {
            return !string.IsNullOrWhiteSpace(path) && Directory.Exists(path);
        }

        private static string FirstExistingDir(string[] candidates)
        {
            for (int i = 0; i < candidates.Length; i++)
            {
                if (Directory.Exists(candidates[i])) return candidates[i];
            }
            return "";
        }

        public static bool IsTargetProcessRunning(string appKey)
        {
            string[] names = GetProcessNames(appKey);
            for (int i = 0; i < names.Length; i++)
            {
                try
                {
                    Process[] ps = Process.GetProcessesByName(names[i]);
                    bool any = ps.Length > 0;
                    for (int j = 0; j < ps.Length; j++) ps[j].Dispose();
                    if (any) return true;
                }
                catch { }
            }
            return false;
        }

        public static void KillTargetProcesses(string appKey)
        {
            string[] names = GetProcessNames(appKey);
            for (int i = 0; i < names.Length; i++)
            {
                try
                {
                    Process[] ps = Process.GetProcessesByName(names[i]);
                    for (int j = 0; j < ps.Length; j++)
                    {
                        try { ps[j].Kill(); ps[j].WaitForExit(2000); } catch { }
                        ps[j].Dispose();
                    }
                }
                catch { }
            }
        }

        private static string[] GetProcessNames(string appKey)
        {
            if (appKey == "Weixin") return new string[] { "Weixin" };
            if (appKey == "Wechat") return new string[] { "WeChat" };
            if (appKey == "QQNT") return new string[] { "QQ" };
            return new string[0];
        }

        /// <summary>
        /// Resolves the concrete target binary path (handling versioned subdirs like WeChat\[3.9.12.55]\WeChatWin.dll,
        /// Weixin\[4.1.x.x]\Weixin.dll, and QQNT\versions\[9.9.x-xxxxx]\resources\app\wrapper.node).
        /// </summary>
        public string ResolveTargetFile(string appKey, string installDir, out string detectedVersion)
        {
            detectedVersion = "";
            if (string.IsNullOrWhiteSpace(installDir) || !Directory.Exists(installDir)) return "";

            if (appKey == "Weixin")
            {
                string direct = Path.Combine(installDir, "Weixin.dll");
                if (File.Exists(direct))
                {
                    detectedVersion = ReadFileVersion(direct);
                    return direct;
                }
                string found = FindNewestVersionedFile(installDir, "Weixin.dll");
                if (!string.IsNullOrEmpty(found))
                {
                    detectedVersion = ReadFileVersion(found);
                    if (string.IsNullOrEmpty(detectedVersion)) detectedVersion = Path.GetFileName(Path.GetDirectoryName(found));
                    return found;
                }
            }
            else if (appKey == "Wechat")
            {
                string direct = Path.Combine(installDir, "WeChatWin.dll");
                if (File.Exists(direct))
                {
                    detectedVersion = ReadFileVersion(direct);
                    return direct;
                }
                string found = FindNewestVersionedFile(installDir, "WeChatWin.dll");
                if (!string.IsNullOrEmpty(found))
                {
                    detectedVersion = ReadFileVersion(found);
                    if (string.IsNullOrEmpty(detectedVersion)) detectedVersion = Path.GetFileName(Path.GetDirectoryName(found));
                    return found;
                }
            }
            else if (appKey == "QQNT")
            {
                string qqExe = Path.Combine(installDir, "QQ.exe");
                if (File.Exists(qqExe)) detectedVersion = ReadFileVersion(qqExe);

                string versionsDir = Path.Combine(installDir, "versions");
                if (Directory.Exists(versionsDir))
                {
                    string[] subDirs = Directory.GetDirectories(versionsDir);
                    string bestNode = "";
                    Version bestVer = new Version(0, 0, 0, 0);
                    for (int i = 0; i < subDirs.Length; i++)
                    {
                        string candidate = Path.Combine(subDirs[i], "resources", "app", "wrapper.node");
                        if (!File.Exists(candidate)) continue;
                        string folderName = Path.GetFileName(subDirs[i]);
                        Version v = ParseSafeVersion(folderName);
                        if (string.IsNullOrEmpty(bestNode) || v >= bestVer)
                        {
                            bestVer = v;
                            bestNode = candidate;
                            if (string.IsNullOrEmpty(detectedVersion)) detectedVersion = folderName;
                        }
                    }
                    if (!string.IsNullOrEmpty(bestNode)) return bestNode;
                }

                string directNode = Path.Combine(installDir, "resources", "app", "wrapper.node");
                if (File.Exists(directNode)) return directNode;
            }
            return "";
        }

        private static string FindNewestVersionedFile(string installDir, string fileName)
        {
            string bestPath = "";
            Version bestVer = new Version(0, 0, 0, 0);
            try
            {
                string[] dirs = Directory.GetDirectories(installDir);
                for (int i = 0; i < dirs.Length; i++)
                {
                    string candidate = Path.Combine(dirs[i], fileName);
                    if (!File.Exists(candidate)) continue;
                    string folderName = Path.GetFileName(dirs[i]);
                    Version v = ParseSafeVersion(folderName.Trim('[', ']'));
                    if (string.IsNullOrEmpty(bestPath) || v >= bestVer)
                    {
                        bestVer = v;
                        bestPath = candidate;
                    }
                }
            }
            catch { }
            return bestPath;
        }

        public static string ReadFileVersion(string filePath)
        {
            try
            {
                FileVersionInfo info = FileVersionInfo.GetVersionInfo(filePath);
                if (!string.IsNullOrWhiteSpace(info.FileVersion)) return info.FileVersion.Trim();
                if (!string.IsNullOrWhiteSpace(info.ProductVersion)) return info.ProductVersion.Trim();
            }
            catch { }
            return "";
        }

        public static Version ParseSafeVersion(string verStr)
        {
            if (string.IsNullOrWhiteSpace(verStr)) return new Version(0, 0, 0, 0);
            string normalized = verStr.Trim().Replace('-', '.');
            MatchCollection nums = Regex.Matches(normalized, @"\d+");
            int[] parts = new int[] { 0, 0, 0, 0 };
            for (int i = 0; i < Math.Min(4, nums.Count); i++)
            {
                int val;
                if (int.TryParse(nums[i].Value, out val)) parts[i] = val;
            }
            return new Version(parts[0], parts[1], parts[2], parts[3]);
        }

        public static bool IsVersionInRange(string versionStr, string startVer, string endVer)
        {
            Version v = ParseSafeVersion(versionStr);
            if (!string.IsNullOrWhiteSpace(startVer))
            {
                Version s = ParseSafeVersion(startVer);
                if (v < s) return false;
            }
            if (!string.IsNullOrWhiteSpace(endVer))
            {
                Version e = ParseSafeVersion(endVer);
                if (v > e) return false;
            }
            return true;
        }

        public PatchInspectResult Inspect(string appKey, string installDir)
        {
            PatchInspectResult res = new PatchInspectResult
            {
                AppKey = appKey,
                InstallDir = installDir ?? "",
                IsProcessRunning = IsTargetProcessRunning(appKey)
            };

            if (_bag == null || _bag.Apps == null || !_bag.Apps.ContainsKey(appKey))
            {
                res.StatusMessage = "未加载到 " + appKey + " 的特征码规则，请点击「云端更新特征码」。";
                return res;
            }

            string ver;
            string targetPath = ResolveTargetFile(appKey, installDir, out ver);
            res.DetectedVersion = ver;
            res.TargetFilePath = targetPath;
            res.TargetExists = !string.IsNullOrEmpty(targetPath) && File.Exists(targetPath);
            if (!res.TargetExists)
            {
                res.StatusMessage = "未在该目录找到目标文件，请选择正确的软件安装目录。";
                return res;
            }

            res.BackupFilePath = targetPath + ".aro.bak";
            res.BackupExists = File.Exists(res.BackupFilePath);

            PatchAppInfo appInfo = _bag.Apps[appKey];
            string fileKey = Path.GetFileName(targetPath);
            List<PatchReplacePattern> patterns = FindPatternsForVersion(appInfo, fileKey, ver);
            res.MatchedPatterns = patterns;

            if (patterns.Count == 0)
            {
                res.StatusMessage = string.Format("已找到 {0}（版本 {1}），但当前规则库暂未覆盖此版本，可尝试点击「云端更新特征码」。", fileKey, ver);
                return res;
            }

            byte[] fileBytes;
            try
            {
                fileBytes = File.ReadAllBytes(targetPath);
            }
            catch (Exception ex)
            {
                res.StatusMessage = "读取目标文件失败（可能被占用或权限不足）: " + ex.Message;
                return res;
            }

            foreach (PatchReplacePattern p in patterns)
            {
                string cat = string.IsNullOrWhiteSpace(p.Category) ? "防撤回" : p.Category;
                if (!res.AvailableCategories.Contains(cat)) res.AvailableCategories.Add(cat);

                List<int> searchHits = FuzzyByteMatcher.MatchAll(fileBytes, p.Search);
                List<int> replaceHits = FuzzyByteMatcher.MatchAll(fileBytes, p.Replace);
                if (searchHits.Count == 0 && replaceHits.Count > 0)
                {
                    if (!res.AlreadyPatchedCategories.Contains(cat)) res.AlreadyPatchedCategories.Add(cat);
                }
            }

            if (res.AlreadyPatchedCategories.Count > 0)
            {
                res.StatusMessage = string.Format("就绪（版本 {0}）· 已应用: {1}", ver, string.Join(" / ", res.AlreadyPatchedCategories.ToArray()));
            }
            else
            {
                res.StatusMessage = string.Format("就绪（版本 {0}）· 匹配到 {1} 条规则，可直接打补丁", ver, patterns.Count);
            }
            return res;
        }

        private static List<PatchReplacePattern> FindPatternsForVersion(PatchAppInfo appInfo, string fileKey, string versionStr)
        {
            List<PatchReplacePattern> result = new List<PatchReplacePattern>();
            if (appInfo == null || appInfo.FileCommonModifyInfos == null) return result;

            List<PatchCommonModifyInfo> list = null;
            if (!appInfo.FileCommonModifyInfos.TryGetValue(fileKey, out list))
            {
                // Case-insensitive lookup fallback
                foreach (KeyValuePair<string, List<PatchCommonModifyInfo>> kv in appInfo.FileCommonModifyInfos)
                {
                    if (string.Equals(kv.Key, fileKey, StringComparison.OrdinalIgnoreCase))
                    {
                        list = kv.Value;
                        break;
                    }
                }
            }
            if (list == null) return result;

            for (int i = 0; i < list.Count; i++)
            {
                PatchCommonModifyInfo info = list[i];
                if (IsVersionInRange(versionStr, info.StartVersion, info.EndVersion) && info.ReplacePatterns != null)
                {
                    result.AddRange(info.ReplacePatterns);
                    break; // Use the first matching version range (ordered newest-first in patch.json)
                }
            }
            return result;
        }

        public PatchApplyResult ApplyPatch(string appKey, string installDir, HashSet<string> selectedCategories)
        {
            PatchApplyResult res = new PatchApplyResult();
            if (selectedCategories == null || selectedCategories.Count == 0)
            {
                res.Success = false;
                res.Message = "请至少勾选一项要应用的补丁功能（如「防撤回」）。";
                return res;
            }

            PatchInspectResult inspect = Inspect(appKey, installDir);
            if (!inspect.TargetExists)
            {
                res.Success = false;
                res.Message = inspect.StatusMessage;
                return res;
            }

            if (inspect.IsProcessRunning)
            {
                res.Success = false;
                res.Message = "目标客户端正在运行中，请先彻底退出后再应用补丁。";
                return res;
            }

            List<PatchReplacePattern> targetPatterns = inspect.MatchedPatterns
                .Where(p => selectedCategories.Contains(string.IsNullOrWhiteSpace(p.Category) ? "防撤回" : p.Category))
                .ToList();

            if (targetPatterns.Count == 0)
            {
                res.Success = false;
                res.Message = "当前版本没有对应所选功能的特征码规则。";
                return res;
            }

            byte[] data;
            try
            {
                data = File.ReadAllBytes(inspect.TargetFilePath);
            }
            catch (Exception ex)
            {
                res.Success = false;
                res.Message = "读取目标文件失败: " + ex.Message;
                return res;
            }

            string shaBefore = ComputeSha1(data);
            res.Logs.Add("目标文件: " + inspect.TargetFilePath);
            res.Logs.Add("文件版本: " + inspect.DetectedVersion + " | 修改前 SHA1: " + shaBefore);

            // Backup pristine original before modifying (never overwrite existing backup!)
            if (!File.Exists(inspect.BackupFilePath))
            {
                try
                {
                    File.Copy(inspect.TargetFilePath, inspect.BackupFilePath, false);
                    res.Logs.Add("已自动备份原版文件至: " + inspect.BackupFilePath);
                }
                catch (Exception ex)
                {
                    res.Success = false;
                    res.Message = "创建原版备份失败（请尝试以管理员身份运行本程序）: " + ex.Message;
                    return res;
                }
            }
            else
            {
                res.Logs.Add("检测到已有原版备份，保留不覆盖: " + inspect.BackupFilePath);
            }

            int appliedCount = 0;
            int alreadyCount = 0;

            for (int i = 0; i < targetPatterns.Count; i++)
            {
                PatchReplacePattern p = targetPatterns[i];
                string cat = string.IsNullOrWhiteSpace(p.Category) ? "防撤回" : p.Category;
                List<int> hits = FuzzyByteMatcher.MatchAll(data, p.Search);
                if (hits.Count == 1)
                {
                    int changedBytes = FuzzyByteMatcher.ApplyReplaceAt(data, hits[0], p.Replace);
                    appliedCount++;
                    res.TotalPatchedOffsets++;
                    res.Logs.Add(string.Format("[成功] [{0}] 特征 #{1} 命中偏移 0x{2:X}，改写 {3} 字节", cat, i + 1, hits[0], changedBytes));
                }
                else if (hits.Count == 0)
                {
                    List<int> alreadyHits = FuzzyByteMatcher.MatchAll(data, p.Replace);
                    if (alreadyHits.Count > 0)
                    {
                        alreadyCount++;
                        res.Logs.Add(string.Format("[跳过] [{0}] 特征 #{1} 已经打过补丁（偏移 0x{2:X}）", cat, i + 1, alreadyHits[0]));
                    }
                    else
                    {
                        res.Logs.Add(string.Format("[未命中] [{0}] 特征 #{1} 未找到匹配字节（版本特征可能已变化）", cat, i + 1));
                    }
                }
                else
                {
                    res.Logs.Add(string.Format("[安全中止] [{0}] 特征 #{1} 命中 {2} 处（非唯一匹配，为防止损坏文件已跳过）", cat, i + 1, hits.Count));
                }
            }

            if (appliedCount == 0 && alreadyCount > 0)
            {
                res.Success = true;
                res.Message = "该文件已经应用过所选补丁，无需重复修改。";
                return res;
            }

            if (appliedCount == 0)
            {
                res.Success = false;
                res.Message = "未能安全匹配特征码（0 处写入），原文件未被修改。请尝试点击「云端更新特征码」。";
                return res;
            }

            try
            {
                File.WriteAllBytes(inspect.TargetFilePath, data);
                string shaAfter = ComputeSha1(data);
                res.Logs.Add("修改后 SHA1: " + shaAfter);
                res.Success = true;
                res.Message = string.Format("补丁应用成功！共精确改写 {0} 处特征，重启客户端即可生效。", appliedCount);
                return res;
            }
            catch (Exception ex)
            {
                res.Success = false;
                res.Message = "写入目标文件失败（Program Files 目录通常需要右键「以管理员身份运行」）: " + ex.Message;
                return res;
            }
        }

        public PatchApplyResult RestoreBackup(string appKey, string installDir)
        {
            PatchApplyResult res = new PatchApplyResult();
            PatchInspectResult inspect = Inspect(appKey, installDir);
            if (!inspect.TargetExists)
            {
                res.Success = false;
                res.Message = inspect.StatusMessage;
                return res;
            }
            if (inspect.IsProcessRunning)
            {
                res.Success = false;
                res.Message = "目标客户端正在运行中，请先彻底退出后再还原原版文件。";
                return res;
            }
            if (!File.Exists(inspect.BackupFilePath))
            {
                res.Success = false;
                res.Message = "未找到备份文件（" + inspect.BackupFilePath + "），当前文件可能尚未打过补丁。";
                return res;
            }

            try
            {
                File.Copy(inspect.BackupFilePath, inspect.TargetFilePath, true);
                File.Delete(inspect.BackupFilePath);
                res.Logs.Add("已从备份恢复原版文件: " + inspect.TargetFilePath);
                res.Success = true;
                res.Message = "已成功还原为原版未修改文件！";
                return res;
            }
            catch (Exception ex)
            {
                res.Success = false;
                res.Message = "还原失败（请尝试以管理员身份运行）: " + ex.Message;
                return res;
            }
        }

        private static string ComputeSha1(byte[] data)
        {
            using (SHA1 sha = SHA1.Create())
            {
                byte[] hash = sha.ComputeHash(data);
                StringBuilder sb = new StringBuilder(hash.Length * 2);
                for (int i = 0; i < hash.Length; i++) sb.Append(hash[i].ToString("x2"));
                return sb.ToString();
            }
        }
    }
}
