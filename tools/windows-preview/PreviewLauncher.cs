using System;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Diagnostics;
using System.Collections.Generic;
class PreviewLauncher {
    static int Main(string[] args) {
        try {
            bool verify = args.Length == 1 && args[0] == "--verify-only";
            if (args.Length != 0 && !verify) throw new Exception("Usage: no arguments, or --verify-only");
            string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            if (String.IsNullOrWhiteSpace(local)) throw new Exception("Local application data unavailable");
            string home = Path.Combine(local, "Printshop POS Preview", Guid.NewGuid().ToString("N"));
            string app = Path.Combine(home, "app");
            Directory.CreateDirectory(app);
            string archive = Path.Combine(home, "payload.zip");
            using (Stream input = Assembly.GetExecutingAssembly().GetManifestResourceStream("printshop-preview.zip")) {
                if (input == null) throw new Exception("Missing package");
                using (FileStream output = new FileStream(archive, FileMode.CreateNew)) input.CopyTo(output);
            }
            ZipFile.ExtractToDirectory(archive, app);
            File.Delete(archive);
            string node = Path.Combine(app, "runtime", "node.exe");
            Run(node, app, home, "--input-type=module -e \"import fs from 'node:fs'; import {verifyRelease} from './scripts/install.mjs'; verifyRelease(process.cwd(),JSON.parse(fs.readFileSync('RELEASE-MANIFEST.json')));\"");
            if (verify) { Console.WriteLine("PREVIEW_PAYLOAD_VERIFIED"); return 0; }
            Console.WriteLine("PRINTSHOP POS — TEST ONLY");
            Console.WriteLine("New private test data folder: " + Path.Combine(home, "data"));
            Console.WriteLine("No existing POS data is imported. Close other POS instances before starting. Ctrl+C stops the preview.");
            Run(node, app, home, "--input-type=module -e \"import {run} from './scripts/windows/lifecycle.mjs'; await run(process.env.PRINTSHOP_PREVIEW_HOME);\"");
            return 0;
        } catch (Exception ex) {
            Console.Error.WriteLine("Preview could not start: " + ex.Message);
            if (!Console.IsInputRedirected) { Console.WriteLine("Press Enter to close."); Console.ReadLine(); }
            return 1;
        }
    }
    static void Run(string node,string app,string home,string arguments) {
        var start = new ProcessStartInfo(node, arguments);
        start.WorkingDirectory = app;
        start.UseShellExecute = false;
        var remove = new List<string>();
        foreach (string key in start.EnvironmentVariables.Keys) {
            if (key.StartsWith("POS_",StringComparison.OrdinalIgnoreCase) || key.StartsWith("NODE_",StringComparison.OrdinalIgnoreCase) || key.StartsWith("DOTENV_",StringComparison.OrdinalIgnoreCase)) remove.Add(key);
        }
        foreach (string key in remove) start.EnvironmentVariables.Remove(key);
        start.EnvironmentVariables["PRINTSHOP_PREVIEW_HOME"] = home;
        using (Process process = Process.Start(start)) {
            process.WaitForExit();
            if (process.ExitCode != 0) throw new Exception("Bundled application returned " + process.ExitCode);
        }
    }
}
