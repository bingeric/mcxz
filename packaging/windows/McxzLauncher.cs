// MCXZ.exe -- a small native Windows launcher for MCXZ.
//
// Why this exists: jpackage would produce a nicer artefact (it bundles a
// trimmed Java runtime inside the image), but it refuses to run in some
// restricted environments and needs a full JDK on the build machine. This
// launcher needs nothing but the Windows C# compiler that ships with the
// .NET Framework, so `gradlew dist` works anywhere on Windows.
//
// Two shapes are supported:
//
//   * MCXZ.exe alone. The application jar is embedded in the executable as a
//     managed resource. On first start it is extracted to
//     %LOCALAPPDATA%\MCXZ\app\<stamp>\mcxz.jar and reused afterwards. This is
//     the "one file to hand someone" shape.
//   * MCXZ.exe next to mcxz.jar. The jar on disk wins, which makes it possible
//     to swap in a rebuilt jar without recompiling the launcher.
//
// Either way the user still needs a Java 21+ runtime. MCXZ.exe does NOT contain
// one: packing a jlink runtime into the exe would roughly quintuple its size and
// still not cover the JVM the game itself needs. It looks for java.exe in this
// order, and says so in a dialog when nothing is found:
//
//   1. <folder of MCXZ.exe>\runtime\bin\java.exe   (drop a runtime here to ship it)
//   2. %JAVA_HOME%\bin\java.exe
//   3. java.exe on PATH
//
// Build: see the `windowsLauncher` task in build.gradle.kts.
// Target framework: .NET Framework 4.x, C# 5 syntax only (that is what the
// in-box csc.exe accepts).

using System;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Reflection;
using System.Text;
using System.Windows.Forms;

internal static class Program
{
    private const string JarName = "mcxz.jar";
    private const string EmbeddedJar = "mcxz.jar";
    private const string RuntimeFolder = "runtime";
    private const int CapturedTailLimit = 4000;

    private static readonly StringBuilder Captured = new StringBuilder();
    private static readonly object Gate = new object();

    [STAThread]
    private static int Main(string[] args)
    {
        string baseDir = AppDomain.CurrentDomain.BaseDirectory;

        string jar = FindJar(baseDir);
        if (jar == null)
        {
            try
            {
                jar = ExtractEmbeddedJar();
            }
            catch (Exception error)
            {
                return Fail("MCXZ could not start: the built-in application could not be unpacked.\r\n\r\n"
                    + "Tried:\r\n  " + string.Join("\r\n  ", CandidateCacheRoots()) + "\r\n\r\n"
                    + error.Message);
            }
        }

        if (jar == null)
        {
            return Fail("MCXZ could not start: " + JarName + " is missing.\r\n\r\n"
                + "Put " + JarName + " next to MCXZ.exe, or use an MCXZ.exe that has it built in.\r\n\r\n"
                + "Looked in: " + baseDir);
        }

        string java = FindJava(baseDir);
        if (java == null)
        {
            return Fail("MCXZ could not start: no Java runtime was found.\r\n\r\n"
                + "MCXZ needs Java 21 or newer, from https://adoptium.net or any OpenJDK build.\r\n\r\n"
                + "Either install one and set JAVA_HOME, or place a Java runtime in:\r\n"
                + Path.Combine(baseDir, RuntimeFolder) + "\r\n\r\n"
                + "Looked for java.exe in:\r\n"
                + "  - " + Path.Combine(baseDir, RuntimeFolder) + "\\bin\r\n"
                + "  - %JAVA_HOME%\\bin\r\n"
                + "  - every folder on PATH");
        }

        ProcessStartInfo start = new ProcessStartInfo();
        start.FileName = java;
        start.WorkingDirectory = baseDir;
        start.UseShellExecute = false;
        start.CreateNoWindow = true;
        start.RedirectStandardOutput = true;
        start.RedirectStandardError = true;

        StringBuilder command = new StringBuilder();
        AppendArgument(command, "-Dfile.encoding=UTF-8");

        string extra = Environment.GetEnvironmentVariable("MCXZ_OPTS");
        if (extra != null && extra.Trim().Length > 0)
        {
            foreach (string option in extra.Split(' '))
            {
                string trimmed = option.Trim();
                if (trimmed.Length > 0)
                {
                    AppendArgument(command, trimmed);
                }
            }
        }

        AppendArgument(command, "-jar");
        AppendArgument(command, jar);
        for (int i = 0; i < args.Length; i++)
        {
            AppendArgument(command, args[i]);
        }
        start.Arguments = command.ToString();

        Process process;
        try
        {
            process = Process.Start(start);
        }
        catch (Exception error)
        {
            return Fail("MCXZ could not start Java.\r\n\r\n" + java + "\r\n\r\n" + error.Message);
        }

        if (process == null)
        {
            return Fail("MCXZ could not start Java: " + java);
        }

        process.OutputDataReceived += delegate(object sender, DataReceivedEventArgs e)
        {
            Remember(e.Data);
        };
        process.ErrorDataReceived += delegate(object sender, DataReceivedEventArgs e)
        {
            Remember(e.Data);
        };
        process.BeginOutputReadLine();
        process.BeginErrorReadLine();
        process.WaitForExit();

        // A clean close (the user closed the window) must not show a dialog.
        if (process.ExitCode != 0)
        {
            string tail = Tail();
            return Fail("MCXZ closed with exit code "
                + process.ExitCode.ToString(CultureInfo.InvariantCulture) + "."
                + (tail.Length == 0 ? string.Empty : "\r\n\r\n" + tail));
        }

        return 0;
    }

    private static string FindJar(string baseDir)
    {
        string exact = Path.Combine(baseDir, JarName);
        if (File.Exists(exact))
        {
            return exact;
        }

        // Fall back to any other jar sitting next to the exe, so renaming the
        // artefact does not break the launcher.
        string[] candidates = Directory.GetFiles(baseDir, "*.jar");
        return candidates.Length > 0 ? candidates[0] : null;
    }

    /// <summary>
    /// Writes the embedded jar to a per-user cache folder and returns its path,
    /// or null when this executable was built without an embedded jar.
    /// </summary>
    private static string ExtractEmbeddedJar()
    {
        Assembly self = Assembly.GetExecutingAssembly();
        using (Stream packed = self.GetManifestResourceStream(EmbeddedJar))
        {
            if (packed == null)
            {
                return null;
            }

            // The stamp is the resource length plus the executable's build time, so
            // replacing the exe always yields a new folder and never reuses a stale
            // half-written jar. Old folders are left alone: a few megabytes in the
            // user's own profile is cheaper than deleting files we did not create.
            string stamp = packed.Length.ToString(CultureInfo.InvariantCulture) + "-"
                + File.GetLastWriteTimeUtc(self.Location).Ticks.ToString(CultureInfo.InvariantCulture);

            Exception failure = null;
            string[] roots = CandidateCacheRoots();
            for (int i = 0; i < roots.Length; i++)
            {
                try
                {
                    return ExtractTo(Path.Combine(roots[i], stamp), packed);
                }
                catch (IOException error)
                {
                    // Keep the first reason: that is the one about the preferred folder.
                    if (failure == null)
                    {
                        failure = error;
                    }
                }
                catch (UnauthorizedAccessException error)
                {
                    if (failure == null)
                    {
                        failure = error;
                    }
                }
            }

            throw failure ?? new IOException("no writable folder for the extracted application");
        }
    }

    private static string ExtractTo(string folder, Stream packed)
    {
        string target = Path.Combine(folder, JarName);
        if (File.Exists(target) && new FileInfo(target).Length == packed.Length)
        {
            return target;
        }

        Directory.CreateDirectory(folder);
        string partial = target + ".partial";
        using (FileStream output = new FileStream(partial, FileMode.Create, FileAccess.Write, FileShare.None))
        {
            byte[] buffer = new byte[81920];
            int read;
            while ((read = packed.Read(buffer, 0, buffer.Length)) > 0)
            {
                output.Write(buffer, 0, read);
            }
        }

        if (File.Exists(target))
        {
            File.Delete(target);
        }

        File.Move(partial, target);
        return target;
    }

    /// <summary>
    /// Places to unpack the embedded jar, best first. Per-user application data is
    /// the right home for it, but locked-down machines exist, so temp and the
    /// executable's own folder are tried before giving up.
    /// </summary>
    private static string[] CandidateCacheRoots()
    {
        System.Collections.Generic.List<string> roots = new System.Collections.Generic.List<string>();

        string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        if (!string.IsNullOrEmpty(local))
        {
            roots.Add(Path.Combine(local, "MCXZ", "app"));
        }

        string temp = Path.GetTempPath();
        if (!string.IsNullOrEmpty(temp))
        {
            roots.Add(Path.Combine(temp, "MCXZ", "app"));
        }

        string beside = AppDomain.CurrentDomain.BaseDirectory;
        if (!string.IsNullOrEmpty(beside))
        {
            roots.Add(Path.Combine(beside, "MCXZ-data"));
        }

        return roots.ToArray();
    }

    private static string FindJava(string baseDir)
    {
        string bundled = FindJavaIn(Path.Combine(baseDir, RuntimeFolder + Path.DirectorySeparatorChar + "bin"));
        if (bundled != null)
        {
            return bundled;
        }

        string home = Environment.GetEnvironmentVariable("JAVA_HOME");
        if (home != null && home.Trim().Length > 0)
        {
            string fromHome = FindJavaIn(Path.Combine(home.Trim(), "bin"));
            if (fromHome != null)
            {
                return fromHome;
            }
        }

        string path = Environment.GetEnvironmentVariable("PATH");
        if (path == null)
        {
            return null;
        }

        string[] folders = path.Split(Path.PathSeparator);
        for (int i = 0; i < folders.Length; i++)
        {
            string folder = folders[i].Trim();
            if (folder.Length == 0)
            {
                continue;
            }

            string found = FindJavaIn(folder);
            if (found != null)
            {
                return found;
            }
        }

        return null;
    }

    private static string FindJavaIn(string folder)
    {
        if (folder == null || folder.Length == 0 || !Directory.Exists(folder))
        {
            return null;
        }

        // java.exe rather than javaw.exe: the process is started without a
        // console window anyway, and keeping stderr lets us show the reason
        // when the JVM refuses to start.
        string java = Path.Combine(folder, "java.exe");
        if (File.Exists(java))
        {
            return java;
        }

        string javaw = Path.Combine(folder, "javaw.exe");
        if (File.Exists(javaw))
        {
            return javaw;
        }

        return null;
    }


    private static void AppendArgument(StringBuilder command, string value)
    {
        if (command.Length > 0)
        {
            command.Append(' ');
        }

        bool quote = value.Length == 0 || value.IndexOf(' ') >= 0 || value.IndexOf('\t') >= 0 || value.IndexOf('"') >= 0;
        if (!quote)
        {
            command.Append(value);
            return;
        }

        command.Append('"');
        int backslashes = 0;
        for (int i = 0; i < value.Length; i++)
        {
            char c = value[i];
            if (c == '\\')
            {
                backslashes++;
                command.Append(c);
                continue;
            }

            if (c == '"')
            {
                command.Append('\\', backslashes + 1);
                command.Append('"');
                backslashes = 0;
                continue;
            }

            command.Append(c);
            backslashes = 0;
        }

        command.Append('\\', backslashes);
        command.Append('"');
    }

    private static void Remember(string line)
    {
        if (line == null)
        {
            return;
        }

        lock (Gate)
        {
            Captured.AppendLine(line);
            if (Captured.Length > CapturedTailLimit * 2)
            {
                Captured.Remove(0, Captured.Length - CapturedTailLimit);
            }
        }
    }

    private static string Tail()
    {
        lock (Gate)
        {
            string all = Captured.ToString().Trim();
            if (all.Length <= CapturedTailLimit)
            {
                return all;
            }

            return "..." + all.Substring(all.Length - CapturedTailLimit);
        }
    }

    private static int Fail(string message)
    {
        MessageBox.Show(message, "MCXZ", MessageBoxButtons.OK, MessageBoxIcon.Error);
        return 1;
    }
}
