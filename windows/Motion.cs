using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Animation;

namespace NEC.Desktop;

// Animate controls, never the emulator surface or its coordinate transform.
internal static class Motion
{
    public static bool Enabled { get; set; } = true;
    static bool Allowed => Enabled && SystemParameters.ClientAreaAnimation;
    static DoubleAnimation Ease(double from, double to, int ms) =>
        new(from,to,TimeSpan.FromMilliseconds(ms)) {
            EasingFunction=new CubicEase { EasingMode=EasingMode.EaseOut }, FillBehavior=FillBehavior.Stop
        };

    public static void Enter(FrameworkElement element,double x=0,double y=9)
    {
        if(!Allowed) return;
        var shift=new TranslateTransform();
        element.RenderTransform=shift;
        element.BeginAnimation(UIElement.OpacityProperty,Ease(.16,1,185));
        if(x!=0) shift.BeginAnimation(TranslateTransform.XProperty,Ease(x,0,235));
        if(y!=0) shift.BeginAnimation(TranslateTransform.YProperty,Ease(y,0,220));
    }

    public static void Width(FrameworkElement element,double width,bool collapse=false)
    {
        var before=element.ActualWidth;
        element.BeginAnimation(FrameworkElement.WidthProperty,null);
        element.Width=width;
        if(Allowed && element.IsLoaded && Math.Abs(before-width)>1)
        {
            var tween=Ease(before,width,195);
            if(collapse) tween.Completed+=(_,_)=>{
                if(element.Width==0) element.Visibility=Visibility.Collapsed;
            };
            element.BeginAnimation(FrameworkElement.WidthProperty,tween);
        }
        else if(collapse) element.Visibility=Visibility.Collapsed;
    }
    public static void Hover(Button button)
    {
        void Shade(double target)
        {
            if(!Allowed || button.Template?.FindName("Shade",button) is not Border layer) return;
            layer.BeginAnimation(UIElement.OpacityProperty,Ease(target>0?0:.055,target,115));
        }
        button.MouseEnter+=(_,_)=>Shade(.055);
        button.MouseLeave+=(_,_)=>Shade(0);
    }
    public static void Lift(FrameworkElement element)
    {
        var shift=new TranslateTransform();
        element.RenderTransform=shift;
        void To(double target)
        {
            double from=shift.Y;
            shift.BeginAnimation(TranslateTransform.YProperty,null);
            shift.Y=Allowed ? target : 0;
            if(Allowed) shift.BeginAnimation(TranslateTransform.YProperty,Ease(from,target,140));
        }
        element.MouseEnter+=(_,_)=>To(-3);
        element.MouseLeave+=(_,_)=>To(0);
    }
}
