using System;
using System.Collections.Generic;
using System.Security.Claims;
using System.Security.Cryptography;
using System.Text;
using System.Text.Encodings.Web;
using System.Text.Json;
using System.Threading.Tasks;
using LeHoangCloudServer.Models;
using Microsoft.AspNetCore.Authentication;
using Microsoft.Extensions.Logging;
using Microsoft.Extensions.Options;

namespace LeHoangCloudServer.Services;

public static class PasswordHasher
{
    private const int SaltSize = 16;
    private const int KeySize = 32;
    private const int Iterations = 100_000;
    private const string Prefix = "PBKDF2";

    public static bool IsHashed(string? stored)
    {
        return !string.IsNullOrEmpty(stored) && stored.StartsWith(Prefix + "$", StringComparison.Ordinal);
    }

    public static string Hash(string password)
    {
        byte[] salt = RandomNumberGenerator.GetBytes(SaltSize);
        byte[] hash = Rfc2898DeriveBytes.Pbkdf2(
            Encoding.UTF8.GetBytes(password ?? string.Empty),
            salt,
            Iterations,
            HashAlgorithmName.SHA256,
            KeySize);
        return $"{Prefix}${Iterations}${Convert.ToBase64String(salt)}${Convert.ToBase64String(hash)}";
    }

    public static bool Verify(string password, string? stored)
    {
        if (string.IsNullOrEmpty(stored)) return false;
        if (!IsHashed(stored))
        {
            return string.Equals(password ?? string.Empty, stored, StringComparison.Ordinal);
        }

        string[] parts = stored.Split('$');
        if (parts.Length != 4) return false;
        if (!int.TryParse(parts[1], out int iter) || iter <= 0) return false;

        try
        {
            byte[] salt = Convert.FromBase64String(parts[2]);
            byte[] expectedHash = Convert.FromBase64String(parts[3]);
            byte[] actualHash = Rfc2898DeriveBytes.Pbkdf2(
                Encoding.UTF8.GetBytes(password ?? string.Empty),
                salt,
                iter,
                HashAlgorithmName.SHA256,
                expectedHash.Length);
            return CryptographicOperations.FixedTimeEquals(actualHash, expectedHash);
        }
        catch
        {
            return false;
        }
    }
}

public class JwtTokenService
{
    private readonly byte[] _secretBytes;

    public JwtTokenService(CloudDatabaseService db)
    {
        string? envSecret = Environment.GetEnvironmentVariable("JWT_SECRET");
        string secret = !string.IsNullOrWhiteSpace(envSecret) ? envSecret.Trim() : db.GetOrCreateJwtSecret();
        _secretBytes = Encoding.UTF8.GetBytes(secret);
    }

    public string GenerateToken(CloudUserAccountItem user, int expireHours = 24)
    {
        long now = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
        long exp = DateTimeOffset.UtcNow.AddHours(expireHours).ToUnixTimeSeconds();

        var header = new Dictionary<string, object>
        {
            ["alg"] = "HS256",
            ["typ"] = "JWT"
        };

        var payload = new Dictionary<string, object>
        {
            ["sub"] = user.Id ?? string.Empty,
            ["unique_name"] = user.Username ?? string.Empty,
            ["name"] = user.FullName ?? string.Empty,
            ["role"] = user.Role ?? "Operator",
            ["orgId"] = user.OrganizationId ?? string.Empty,
            ["siteId"] = user.SiteId ?? string.Empty,
            ["iat"] = now,
            ["exp"] = exp
        };

        string headerB64 = Base64UrlEncode(JsonSerializer.SerializeToUtf8Bytes(header));
        string payloadB64 = Base64UrlEncode(JsonSerializer.SerializeToUtf8Bytes(payload));
        string signingInput = $"{headerB64}.{payloadB64}";

        using var hmac = new HMACSHA256(_secretBytes);
        byte[] sig = hmac.ComputeHash(Encoding.ASCII.GetBytes(signingInput));
        return $"{signingInput}.{Base64UrlEncode(sig)}";
    }

    public ClaimsPrincipal? ValidateToken(string token)
    {
        if (string.IsNullOrWhiteSpace(token)) return null;
        string[] parts = token.Split('.');
        if (parts.Length != 3) return null;

        try
        {
            string signingInput = $"{parts[0]}.{parts[1]}";
            using var hmac = new HMACSHA256(_secretBytes);
            byte[] expectedSig = hmac.ComputeHash(Encoding.ASCII.GetBytes(signingInput));
            byte[] actualSig = Base64UrlDecode(parts[2]);

            if (!CryptographicOperations.FixedTimeEquals(expectedSig, actualSig))
                return null;

            byte[] payloadBytes = Base64UrlDecode(parts[1]);
            using var doc = JsonDocument.Parse(payloadBytes);
            var root = doc.RootElement;

            if (!root.TryGetProperty("exp", out var expProp)) return null;
            long exp = expProp.GetInt64();
            if (DateTimeOffset.UtcNow.ToUnixTimeSeconds() >= exp)
                return null;

            var claims = new List<Claim>();
            if (root.TryGetProperty("sub", out var sub)) claims.Add(new Claim(ClaimTypes.NameIdentifier, sub.GetString() ?? ""));
            if (root.TryGetProperty("unique_name", out var uname)) claims.Add(new Claim(ClaimTypes.Name, uname.GetString() ?? ""));
            if (root.TryGetProperty("role", out var role)) claims.Add(new Claim(ClaimTypes.Role, role.GetString() ?? ""));
            if (root.TryGetProperty("orgId", out var orgId)) claims.Add(new Claim("orgId", orgId.GetString() ?? ""));
            if (root.TryGetProperty("siteId", out var siteId)) claims.Add(new Claim("siteId", siteId.GetString() ?? ""));

            var identity = new ClaimsIdentity(claims, "Bearer");
            return new ClaimsPrincipal(identity);
        }
        catch
        {
            return null;
        }
    }

    private static string Base64UrlEncode(byte[] bytes)
    {
        return Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');
    }

    private static byte[] Base64UrlDecode(string input)
    {
        string padded = input.Replace('-', '+').Replace('_', '/');
        int mod = padded.Length % 4;
        if (mod == 2) padded += "==";
        else if (mod == 3) padded += "=";
        return Convert.FromBase64String(padded);
    }
}

public class JwtBearerAuthHandler : AuthenticationHandler<AuthenticationSchemeOptions>
{
    private readonly JwtTokenService _jwt;

    public JwtBearerAuthHandler(
        IOptionsMonitor<AuthenticationSchemeOptions> options,
        ILoggerFactory logger,
        UrlEncoder encoder,
        JwtTokenService jwt)
        : base(options, logger, encoder)
    {
        _jwt = jwt;
    }

    protected override Task<AuthenticateResult> HandleAuthenticateAsync()
    {
        string? token = null;
        string authHeader = Request.Headers["Authorization"].ToString();
        if (!string.IsNullOrWhiteSpace(authHeader) && authHeader.StartsWith("Bearer ", StringComparison.OrdinalIgnoreCase))
        {
            token = authHeader.Substring("Bearer ".Length).Trim();
        }
        else if (Request.Query.TryGetValue("access_token", out var qToken) && !string.IsNullOrWhiteSpace(qToken))
        {
            token = qToken.ToString().Trim();
        }

        if (string.IsNullOrWhiteSpace(token))
        {
            return Task.FromResult(AuthenticateResult.NoResult());
        }

        var principal = _jwt.ValidateToken(token);
        if (principal == null)
        {
            return Task.FromResult(AuthenticateResult.Fail("Invalid or expired JWT token."));
        }

        var ticket = new AuthenticationTicket(principal, Scheme.Name);
        return Task.FromResult(AuthenticateResult.Success(ticket));
    }
}
