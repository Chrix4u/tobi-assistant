using TobiAssistant.Core;
using Xunit;

public class PageVisionTests
{
    [Fact]
    public void Reports_measured_palette_and_orientation()
    {
        var pixels = new[] { 0xff000000u, 0xffffffffu, 0xffff0000u, 0xff0000ffu };
        var report = PageVision.Analyze(200, 100, pixels);
        Assert.Equal("Landscape", report.Orientation);
        Assert.Equal(25, report.DarkPercent);
        Assert.Equal(25, report.LightPercent);
        Assert.Contains(report.Colors, x => x.Name == "Red" && x.Percent == 25);
        Assert.Contains(report.Colors, x => x.Name == "Blue" && x.Percent == 25);
        Assert.Contains("not object recognition", report.Describe());
    }
    [Fact]
    public void Transparency_is_composited_on_white_and_sampling_is_bounded()
    {
        var report = PageVision.Analyze(100, 100, new[] { 0x00000000u, 0x80000000u });
        Assert.Equal("Square", report.Orientation);
        Assert.Equal(50, report.LightPercent);
        Assert.Equal(0, report.DarkPercent);
        Assert.Throws<ArgumentException>(() => PageVision.Analyze(0, 1, new[] { 0u }));
        Assert.Throws<ArgumentException>(() => PageVision.Analyze(1, 1, new uint[1025]));
    }
}
