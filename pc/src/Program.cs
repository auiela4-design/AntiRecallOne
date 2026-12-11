using System;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;

namespace AntiRecallOnePC
{
    static class Program
    {
        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        private static Mutex _instanceMutex;

        [STAThread]
        static int Main(string[] args)
        {
            bool elevatedMode = false;
            if (args != null)
            {
                for (int i = 0; i < args.Length; i++)
                {
                    if (string.Equals(args[i], "--check", StringComparison.OrdinalIgnoreCase))
                    {
                        return RunHeadlessCheck();
                    }
                    if (string.Equals(args[i], "--elevated", StringComparison.OrdinalIgnoreCase))
                    {
                        elevatedMode = true;
                    }
                }
            }

            bool createdNew = false;
            int attempts = elevatedMode ? 25 : 1;
            for (int i = 0; i < attempts; i++)
            {
                _instanceMutex = new Mutex(true, "AntiRecallOnePC_SingleInstance_v1", out createdNew);
                if (createdNew) break;
                _instanceMutex.Dispose();
                _instanceMutex = null;
                if (i + 1 < attempts) Thread.Sleep(100);
            }

            if (!createdNew)
            {
                MessageBox.Show("AntiRecallOne PC 已经在运行中，请查看右下角系统托盘图标。", "提示", MessageBoxButtons.OK, MessageBoxIcon.Information);
                return 0;
            }

            try
            {
                try { SetProcessDPIAware(); } catch { }
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);

                StorageManager storage = new StorageManager(null);
                using (FileWatcherService fileWatcher = new FileWatcherService(storage))
                using (UiAutomationMonitor uiaMonitor = new UiAutomationMonitor(storage, fileWatcher))
                {
                    fileWatcher.Start();
                    uiaMonitor.Start();

                    using (MainForm form = new MainForm(storage, fileWatcher, uiaMonitor))
                    {
                        Application.Run(form);
                    }

                    uiaMonitor.Stop();
                    fileWatcher.Stop();
                }
            }
            finally
            {
                if (_instanceMutex != null)
                {
                    try { _instanceMutex.ReleaseMutex(); } catch { }
                    _instanceMutex.Dispose();
                    _instanceMutex = null;
                }
            }
            return 0;
        }

        public static void RestartAsAdministrator(Form currentForm)
        {
            try
            {
                if (_instanceMutex != null)
                {
                    try { _instanceMutex.ReleaseMutex(); } catch { }
                    _instanceMutex.Dispose();
                    _instanceMutex = null;
                }

                ProcessStartInfo psi = new ProcessStartInfo();
                psi.FileName = Application.ExecutablePath;
                psi.Arguments = "--elevated";
                psi.UseShellExecute = true;
                psi.Verb = "runas";
                Process.Start(psi);

                if (currentForm != null && !currentForm.IsDisposed)
                {
                    currentForm.Close();
                }
                Application.Exit();
            }
            catch (Exception ex)
            {
                MessageBox.Show("未能获取管理员权限：" + ex.Message, "提示", MessageBoxButtons.OK, MessageBoxIcon.Information);
            }
        }

        private static int RunHeadlessCheck()
        {
            string tmpDir = Path.Combine(Path.GetTempPath(), "AntiRecallOnePC_Check_" + Guid.NewGuid().ToString("N"));
            try
            {
                StorageManager sm = new StorageManager(tmpDir);
                sm.StageTextMessage("wechat", "测试会话", "张三", "这是一条测试文本");
                RecallRecord rec = sm.PromoteRecall("wechat", "测试会话", "\"张三\" 撤回了一条消息", "这是一条测试文本", "张三", "check");
                if (rec == null || rec.Content != "这是一条测试文本") return 2;
                return 0;
            }
            finally
            {
                try { if (Directory.Exists(tmpDir)) Directory.Delete(tmpDir, true); } catch { }
            }
        }
    }
}
