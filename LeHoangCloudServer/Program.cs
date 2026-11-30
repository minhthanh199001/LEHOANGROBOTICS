using LeHoangCloudServer.Hubs;
using LeHoangCloudServer.Services;
using Microsoft.AspNetCore.Authentication;

string resolvedWebRoot = Directory.Exists(Path.Combine(AppContext.BaseDirectory, "wwwroot"))
    ? Path.Combine(AppContext.BaseDirectory, "wwwroot")
    : (Directory.Exists(Path.Combine(Directory.GetCurrentDirectory(), "wwwroot"))
        ? Path.Combine(Directory.GetCurrentDirectory(), "wwwroot")
        : Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "wwwroot")));

var builder = WebApplication.CreateBuilder(new WebApplicationOptions
{
    Args = args,
    WebRootPath = Directory.Exists(resolvedWebRoot) ? resolvedWebRoot : null
});

// Configure listening URLs (supports dynamic Cloud environment variables like PORT or ASPNETCORE_URLS)
var port = Environment.GetEnvironmentVariable("PORT") ?? "5050";
var defaultUrl = Environment.GetEnvironmentVariable("ASPNETCORE_URLS") ?? $"http://0.0.0.0:{port}";
builder.WebHost.UseUrls(defaultUrl);

// 1. Core Services & Security (JWT)
builder.Services.AddSingleton<CloudDatabaseService>();
builder.Services.AddSingleton<JwtTokenService>();
builder.Services.AddSingleton<RobotWebSocketService>();
builder.Services.AddSingleton<FleetSchedulerService>();
builder.Services.AddHostedService(sp => sp.GetRequiredService<FleetSchedulerService>());
builder.Services.AddAuthentication("Bearer")
    .AddScheme<AuthenticationSchemeOptions, JwtBearerAuthHandler>("Bearer", _ => { });
builder.Services.AddAuthorization();
builder.Services.AddControllers();
builder.Services.AddSignalR();

// 2. Cross-Origin Resource Sharing (CORS) for Web & Mobile clients
builder.Services.AddCors(options =>
{
    options.AddPolicy("AllowAll", policy =>
    {
        policy.SetIsOriginAllowed(_ => true)
              .AllowAnyHeader()
              .AllowAnyMethod()
              .AllowCredentials();
    });
});

var app = builder.Build();

app.UseCors("AllowAll");
app.UseDefaultFiles();
var staticContentTypes = new Microsoft.AspNetCore.StaticFiles.FileExtensionContentTypeProvider();
staticContentTypes.Mappings[".apk"] = "application/vnd.android.package-archive";
app.UseStaticFiles(new StaticFileOptions { ContentTypeProvider = staticContentTypes });

app.UseRouting();
app.UseAuthentication();
app.UseAuthorization();

// 3. WebSockets for Android Robots
app.UseWebSockets(new WebSocketOptions
{
    KeepAliveInterval = TimeSpan.FromSeconds(15)
});

app.Map("/ws/robot", async (HttpContext context, RobotWebSocketService wsService) =>
{
    if (context.WebSockets.IsWebSocketRequest)
    {
        using var webSocket = await context.WebSockets.AcceptWebSocketAsync();
        await wsService.HandleRobotConnectionAsync(webSocket, context);
    }
    else
    {
        context.Response.StatusCode = StatusCodes.Status400BadRequest;
        await context.Response.WriteAsync("WebSocket endpoint only.");
    }
});

app.MapControllers();
app.MapHub<FleetHub>("/fleetHub");

// Fallback route to serve index.html for SPA
app.MapFallbackToFile("index.html");

Console.WriteLine("==================================================");
Console.WriteLine("  LÊ HOÀNG ROBOTICS - CLOUD FLEET SERVER v1.0    ");
Console.WriteLine("  Web Cloud Dashboard: http://localhost:5050     ");
Console.WriteLine("  SignalR Realtime Hub: http://localhost:5050/fleetHub");
Console.WriteLine("  REST API Endpoint:   http://localhost:5050/api/fleet ");
Console.WriteLine("==================================================");

app.Run();
