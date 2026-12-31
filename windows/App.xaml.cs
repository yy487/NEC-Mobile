using System.IO;
using System.Text;
using System.Windows;
using System.Windows.Media;

namespace NEC.Desktop;

public partial class App : Application
{
    private Mutex? single;
    private FileStream? playing;
    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        try
        {
            Encoding.RegisterProvider(CodePagesEncodingProvider.Instance);
            Directory.CreateDirectory(Files.Games);
            var settings = Preferences.Load();
            Motion.Enabled=settings.Motion;
            ApplyTheme(settings.Theme);
            if (e.Args is ["--play",string id,string slot] && int.TryParse(slot,out int index) && index is >= -1 and <= States.Last)
            {
                var game = Game.Read(id);
                Environment.CurrentDirectory = game.Folder;
                playing = game.Lease();
                MainWindow = new PlayerWindow(game,settings,index);
            }
            else
            {
                single = new Mutex(true,@"Local\NEC.Mobile.Library.Windows",out bool first);
                if (!first) { MessageBox.Show("游戏库已经打开。","NEC Mobile"); Shutdown(); return; }
                MainWindow = new MainWindow(settings);
            }
            MainWindow.Show();
        }
        catch(Exception error)
        {
            MessageBox.Show(error.GetBaseException().Message,"NEC Mobile",MessageBoxButton.OK,MessageBoxImage.Warning);
            Shutdown(1);
        }
    }
    protected override void OnExit(ExitEventArgs e)
    {
        playing?.Dispose();
        single?.Dispose();
        base.OnExit(e);
    }
    internal static void ApplyTheme(string mode)
    {
        bool dark = mode == "dark" || (mode == "system" &&
            Microsoft.Win32.Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize",
                "AppsUseLightTheme",1) is 0);
        void Set(string name, string light, string night)
        {
            var value = new SolidColorBrush((Color)ColorConverter.ConvertFromString(dark ? night : light));
            value.Freeze();
            Current.Resources[name]=value;
        }
        Set("Canvas","#FCFDFD","#191D22");
        Set("Sidebar","#F0F4F5","#11161B");
        Set("Ink","#18222B","#F0F5F5");
        Set("Soft","#586873","#AABBC5");
        Set("Faint","#83868C","#94979D");
        Set("Line","#E8E8EA","#393A3E");
        Set("Edge","#DADCE0","#494B51");
        Set("Surface","#F6F7F8","#2B2C2F");
        Set("Hover","#EEEEF0","#303135");
        Set("Active","#D9EBE9","#254040");
        Set("Action","#126D65","#86DDCF");
        Set("OnAction","#FFFFFF","#0A302F");
        Set("Accent","#11665F","#91E2D2");
        Set("Tint","#E3F3ED","#203733");
        Set("Amber","#95601C","#EBC38D");
        Set("Warn","#FFF5E5","#413324");
        Set("Red","#BD433C","#FA9F99");
    }
}
