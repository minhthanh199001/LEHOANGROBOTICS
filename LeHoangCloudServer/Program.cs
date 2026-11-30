using LeHoangCloudServer.Hubs;
using LeHoangCloudServer.Services;
using Microsoft.AspNetCore.Authentication;
using MQTTnet.AspNetCore;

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
builder.Services.AddSingleton<MqttBrokerService>();
builder.Services.AddSingleton<ElevatorControllerService>();
builder.Services.AddHostedService(sp => sp.GetRequiredService<ElevatorControllerService>());
int mqttTcpPort = int.TryParse(Environment.GetEnvironmentVariable("MQTT_TCP_PORT"), out int mp) && mp > 0 ? mp : 6061;
builder.Services.AddHostedMqttServer(optionsBuilder =>
{
    optionsBuilder.WithDefaultEndpoint().WithDefaultEndpointPort(mqttTcpPort);
});
builder.Services.AddMqttConnectionHandler();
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
app.MapConnectionHandler<MqttConnectionHandler>("/mqtt", httpConnectionDispatcherOptions =>
{
    httpConnectionDispatcherOptions.WebSockets.SubProtocolSelector =
        protocolList => protocolList.FirstOrDefault() ?? "mqtt";
});

app.UseMqttServer(server =>
{
    var broker = app.Services.GetRequiredService<MqttBrokerService>();
    broker.ConfigureServer(server);
});

// Fallback route to serve index.html for SPA
app.MapFallbackToFile("index.html");

Console.WriteLine("==================================================");
Console.WriteLine("  LÊ HOÀNG ROBOTICS - CLOUD FLEET SERVER v1.0    ");
Console.WriteLine("  Web Cloud Dashboard: http://localhost:5050     ");
Console.WriteLine("  SignalR Realtime Hub: http://localhost:5050/fleetHub");
Console.WriteLine("  REST API Endpoint:   http://localhost:5050/api/fleet ");
Console.WriteLine("  MQTT Broker Port:    mqtt://0.0.0.0:6060             ");
Console.WriteLine("==================================================");

// Ensure NGINX SAN SSL certificate exists for wss://.../mqtt on port 6060
try
{
    string sslDir = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "nginx", "ssl"));
    if (!Directory.Exists(sslDir))
        sslDir = @"F:\EDU\2026\LEHOANGROBOTICS\nginx\ssl";
    Directory.CreateDirectory(sslDir);
    string crtPath = Path.Combine(sslDir, "server.crt");
    string keyPath = Path.Combine(sslDir, "server.key");
    if (!File.Exists(keyPath) || new FileInfo(keyPath).Length < 100)
    {
        using var rsa = System.Security.Cryptography.RSA.Create(2048);
        var req = new System.Security.Cryptography.X509Certificates.CertificateRequest(
            "CN=171.224.241.25", rsa,
            System.Security.Cryptography.HashAlgorithmName.SHA256,
            System.Security.Cryptography.RSASignaturePadding.Pkcs1);
        var san = new System.Security.Cryptography.X509Certificates.SubjectAlternativeNameBuilder();
        san.AddIpAddress(System.Net.IPAddress.Parse("171.224.241.25"));
        san.AddIpAddress(System.Net.IPAddress.Parse("192.168.0.123"));
        san.AddIpAddress(System.Net.IPAddress.Loopback);
        san.AddDnsName("localhost");
        req.CertificateExtensions.Add(san.Build());
        var now = DateTimeOffset.UtcNow;
        using var cert = req.CreateSelfSigned(now.AddDays(-1), now.AddYears(5));
        File.WriteAllText(crtPath, cert.ExportCertificatePem());
        File.WriteAllText(keyPath, rsa.ExportPkcs8PrivateKeyPem());
    }
}
catch { }

app.Run();
