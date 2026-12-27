using Microsoft.Maui.Graphics;

namespace TiktokStreakSaver.Views;

// Layered sky, hills and flame follow Feener's Scene.kt and Flame.kt (MIT).
public sealed class DayScene : GraphicsView, IDrawable
{
    public DayScene()
    {
        Drawable = this;
        InputTransparent = true;
    }

    public bool Complete { get; set; }
    public void Draw(ICanvas c, RectF rect)
    {
        var hour = DateTime.Now.Hour;
        bool dark = hour < 6 || hour >= 20, sunset = hour is >= 17 and < 20;
        var width = rect.Width;
        var height = rect.Height;
        c.SaveState();
        var sky = new LinearGradientPaint
        {
            StartColor = Color.FromArgb(dark ? "#0B122B" : sunset ? "#533572" : "#409DE8"),
            EndColor = Color.FromArgb(dark ? "#324D85" : sunset ? "#FFAC74" : "#DBF3FF"),
            StartPoint = new Point(0, 0), EndPoint = new Point(0, 1)
        };
        c.SetFillPaint(sky, rect);
        c.FillRectangle(rect);
        c.FillColor = Color.FromArgb(dark ? "#FFF3CE" : "#FFD767");
        c.FillCircle(width * .72f, height * .38f, height * .13f);
        for (int i=0; i<22; i++)
        {
            c.FillColor = Colors.White.WithAlpha(.65f);
            if (dark) c.FillCircle(width*((i*37)%101)/101f, height*((i*13)%47)/67f, 1.1f+i%3*.4f);
        }
        foreach (var x in new[]{.12f,.84f})
        {
            float y = height*(x < .5 ? .6f : .48f);
            c.FillColor = Colors.White.WithAlpha(dark ? .14f : .8f);
            c.FillRoundedRectangle(width*x-30, y, 60, 16, 8);
            c.FillCircle(width*x, y, 14);
            c.FillCircle(width*x+14, y, 9);
        }
        c.FillColor = Color.FromArgb(dark ? "#223055" : sunset ? "#B96976" : "#F5CB89");
        c.FillEllipse(-.38f*width, height*.75f, width, height*.6f);
        c.FillColor = Color.FromArgb(dark ? "#162241" : sunset ? "#EAA184" : "#F9DCA8");
        c.FillEllipse(.23f*width, height*.76f, width, height*.6f);
        c.FillColor = BackgroundColor;
        c.FillEllipse(-.22f*width, height*.87f, width*1.44f, height*.7f);
        c.Translate(width/2, height*.90f);
        var scale = Math.Min(.48f, height/390f);
        c.Scale(scale,scale);
        c.Translate(-120,-262);
        var body=new PathF();
        body.MoveTo(104,4);body.CurveTo(150,22,184,62,187,116);body.CurveTo(195,109,200,99,200,86);
        body.CurveTo(215,108,223,138,223,168);body.CurveTo(223,226,179,262,121,262);
        body.CurveTo(62,262,18,226,18,168);body.CurveTo(18,134,36,116,42,80);
        body.CurveTo(56,88,64,100,68,114);body.CurveTo(76,78,124,58,104,4);body.Close();
        c.SetFillPaint(new LinearGradientPaint{StartColor=Color.FromArgb("#FF5A26"), EndColor=Color.FromArgb("#FFB21B"),
            StartPoint=new Point(.5,0),EndPoint=new Point(.5,1)}, new RectF(18,4,205,258));
        c.FillPath(body);
        c.FillColor = Color.FromArgb("#FFE46C");
        c.FillEllipse(43,121,154,130);
        c.StrokeColor = Color.FromArgb("#502512");
        c.FillColor = Color.FromArgb("#502512");
        c.StrokeSize=7;
        c.StrokeLineCap=LineCap.Round;
        foreach(var x in new[]{88,152})
        {
            if(Complete)
            {
                var eye=new PathF();
                eye.MoveTo(x-10,187);eye.QuadTo(x,168,x+10,187);c.DrawPath(eye);
            }
            else { c.FillEllipse(x-8,170,16,23); }
        }
        var smile=new PathF();smile.MoveTo(101,206);smile.QuadTo(120,226,139,206);c.DrawPath(smile);
        c.RestoreState();
    }
}
