using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

internal enum EnrollmentRequestStatus
{
    Pending = 0,
    Approved = 1,
    Rejected = 2,
    Expired = 3
}

/// <summary>
/// Durable, cross-process enrollment request ledger. It stores only public CSR material,
/// proof signatures and issued public certificates; private keys are never accepted.
/// </summary>
internal sealed class EnrollmentRequestStore
{
    internal const int MaxCsrBytes = 16 * 1024;
    internal const int MaxProofBytes = 256;
    internal const int MaxCertificateChainBytes = 64 * 1024;
    internal const int MaxChallengeLifetimeSeconds = 300;
    internal const int MaxPendingRequestLifetimeHours = 24;
    private const int MaxPendingRequestsPerDevice = 5;
    private const int SchemaVersion = 1;
    private const int MaxStoreBytes = 4 * 1024 * 1024;
    private const int MaxRequests = 5000;

    private static readonly Regex DeviceIdPattern =
        new("^[A-Za-z0-9._-]{1,64}$", RegexOptions.CultureInvariant | RegexOptions.Compiled);
    private static readonly JsonSerializerOptions JsonOptions = new() { WriteIndented = true };

    private readonly object _gate = new();
    private readonly string _path;
    private readonly TimeProvider _timeProvider;
    private Ledger _ledger;

    public EnrollmentRequestStore(string path, TimeProvider? timeProvider = null)
    {
        if (string.IsNullOrWhiteSpace(path)) throw new ArgumentException("A store path is required.", nameof(path));
        _path = Path.GetFullPath(path);
        _timeProvider = timeProvider ?? TimeProvider.System;
        _ledger = new Ledger();
        lock (_gate)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            _ledger = Load();
            ExpireDueRequests();
            PruneExpiredNonces();
            Persist();
        }
    }

    public bool TryCreatePending(
        Guid requestId,
        string deviceId,
        ReadOnlySpan<byte> challengePayload,
        ReadOnlySpan<byte> csrDer,
        ReadOnlySpan<byte> proofSignature,
        ReadOnlySpan<byte> challengeNonce,
        DateTimeOffset challengeExpiresAtUtc,
        DateTimeOffset requestExpiresAtUtc)
    {
        if (deviceId is null || !DeviceIdPattern.IsMatch(deviceId))
            return false;

        var now = _timeProvider.GetUtcNow();
        if (requestId == Guid.Empty ||
            challengePayload.IsEmpty || challengePayload.Length > EnrollmentPairingChallengeV1.MaxPayloadBytes ||
            csrDer.IsEmpty || csrDer.Length > MaxCsrBytes ||
            proofSignature.Length is < 8 or > MaxProofBytes ||
            challengeNonce.Length != 32 ||
            challengeExpiresAtUtc <= now ||
            challengeExpiresAtUtc > now.AddSeconds(MaxChallengeLifetimeSeconds) ||
            requestExpiresAtUtc <= now ||
            requestExpiresAtUtc > now.AddHours(MaxPendingRequestLifetimeHours))
            return false;

        var nonceHash = Convert.ToHexString(SHA256.HashData(challengeNonce));
        var submissionSha256 = ComputeSubmissionSha256(deviceId, challengePayload, csrDer, proofSignature, challengeNonce);
        var csr = Convert.ToBase64String(csrDer);
        var proof = Convert.ToBase64String(proofSignature);
        var csrHash = Convert.ToHexString(SHA256.HashData(csrDer));

        lock (_gate)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            _ledger = Load();
            ExpireDueRequests();
            PruneExpiredNonces();
            var lockedNow = _timeProvider.GetUtcNow();
            if (challengeExpiresAtUtc <= lockedNow ||
                requestExpiresAtUtc <= lockedNow ||
                challengeExpiresAtUtc > lockedNow.AddSeconds(MaxChallengeLifetimeSeconds) ||
                requestExpiresAtUtc > lockedNow.AddHours(MaxPendingRequestLifetimeHours))
                return false;
            var requestIdText = requestId.ToString("D");
            var existingRequest = _ledger.Requests.FirstOrDefault(x => x.RequestId == requestIdText);
            if (existingRequest is not null)
            {
                Persist();
                return existingRequest.DeviceId == deviceId &&
                    IsSha256(existingRequest.SubmissionSha256) &&
                    FixedTimeHexEquals(existingRequest.SubmissionSha256, submissionSha256);
            }

            if (_ledger.Requests.Count >= MaxRequests ||
                _ledger.Requests.Count(x => x.DeviceId == deviceId && x.Status == EnrollmentRequestStatus.Pending) >= MaxPendingRequestsPerDevice ||
                _ledger.ConsumedNonces.Any(x => x.NonceSha256 == nonceHash))
            {
                Persist();
                return false;
            }

            _ledger.Requests.Add(new StoredRequest
            {
                RequestId = requestId.ToString("D"),
                DeviceId = deviceId,
                ChallengePayloadBase64 = Convert.ToBase64String(challengePayload),
                CsrDerBase64 = csr,
                ProofSignatureBase64 = proof,
                CsrSha256 = csrHash,
                SubmissionSha256 = submissionSha256,
                CreatedAtUtc = now,
                ExpiresAtUtc = requestExpiresAtUtc,
                Status = EnrollmentRequestStatus.Pending
            });
            _ledger.ConsumedNonces.Add(new ConsumedNonce
            {
                NonceSha256 = nonceHash,
                ExpiresAtUtc = challengeExpiresAtUtc
            });
            Persist();
            return true;
        }
    }

    /// <summary>
    /// Recognizes an exact retry of a request already accepted by this ledger. It intentionally
    /// remains valid after the five-minute pairing challenge expires, because the original
    /// submission was authenticated before being committed.
    /// </summary>
    public bool TryMatchExistingSubmission(
        Guid requestId, string deviceId,
        ReadOnlySpan<byte> challengePayload, ReadOnlySpan<byte> csrDer,
        ReadOnlySpan<byte> proofSignature, ReadOnlySpan<byte> challengeNonce,
        out EnrollmentRequestSnapshot? snapshot)
    {
        snapshot = null;
        if (requestId == Guid.Empty || string.IsNullOrWhiteSpace(deviceId) ||
            challengePayload.IsEmpty || csrDer.IsEmpty || proofSignature.IsEmpty ||
            challengeNonce.Length != 32) return false;

        var fingerprint = ComputeSubmissionSha256(
            deviceId, challengePayload, csrDer, proofSignature, challengeNonce);
        lock (_gate)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            _ledger = Load();
            ExpireDueRequests();
            var item = _ledger.Requests.FirstOrDefault(x => x.RequestId == requestId.ToString("D"));
            if (item is null || item.DeviceId != deviceId ||
                !IsSha256(item.SubmissionSha256) ||
                !FixedTimeHexEquals(item.SubmissionSha256, fingerprint))
            {
                Persist();
                return false;
            }
            Persist();
            snapshot = Snapshot(item);
            return true;
        }
    }

    public IReadOnlyList<EnrollmentRequestSnapshot> List()
    {
        lock (_gate)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            _ledger = Load();
            ExpireDueRequests();
            Persist();
            return _ledger.Requests.Select(Snapshot)
                .OrderByDescending(item => item.CreatedAtUtc)
                .ToArray();
        }
    }

    public EnrollmentRequestSnapshot? Get(Guid requestId)
    {
        if (requestId == Guid.Empty) return null;
        lock (_gate)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            _ledger = Load();
            ExpireDueRequests();
            var item = _ledger.Requests.FirstOrDefault(x => x.RequestId == requestId.ToString("D"));
            Persist();
            return item is null ? null : Snapshot(item);
        }
    }

    public bool TryGetPendingMaterial(Guid requestId, out EnrollmentPendingMaterial? material)
    {
        material = null;
        if (requestId == Guid.Empty) return false;
        lock (_gate)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            _ledger = Load();
            ExpireDueRequests();
            var item = _ledger.Requests.FirstOrDefault(x =>
                x.RequestId == requestId.ToString("D") && x.Status == EnrollmentRequestStatus.Pending);
            if (item is null)
            {
                Persist();
                return false;
            }
            material = new EnrollmentPendingMaterial(
                Guid.Parse(item.RequestId), item.DeviceId,
                Convert.FromBase64String(item.ChallengePayloadBase64),
                Convert.FromBase64String(item.CsrDerBase64),
                Convert.FromBase64String(item.ProofSignatureBase64),
                item.CsrSha256, item.ExpiresAtUtc);
            Persist();
            return true;
        }
    }

    public bool Approve(Guid requestId, ReadOnlySpan<byte> certificateChainDer)
    {
        if (requestId == Guid.Empty || certificateChainDer.IsEmpty ||
            certificateChainDer.Length > MaxCertificateChainBytes) return false;
        var copy = certificateChainDer.ToArray();
        try
        {
            lock (_gate)
            {
                using var fileLock = CrossProcessFileLock.Acquire(_path);
                _ledger = Load();
                ExpireDueRequests();
                var item = _ledger.Requests.FirstOrDefault(x =>
                    x.RequestId == requestId.ToString("D") && x.Status == EnrollmentRequestStatus.Pending);
                if (item is null)
                {
                    Persist();
                    return false;
                }
                item.CertificateChainBase64 = Convert.ToBase64String(copy);
                item.CertificateChainSha256 = Convert.ToHexString(SHA256.HashData(copy));
                item.Status = EnrollmentRequestStatus.Approved;
                item.DecidedAtUtc = _timeProvider.GetUtcNow();
                Persist();
                return true;
            }
        }
        finally { CryptographicOperations.ZeroMemory(copy); }
    }

    public bool Reject(Guid requestId)
    {
        if (requestId == Guid.Empty) return false;
        lock (_gate)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            _ledger = Load();
            ExpireDueRequests();
            var item = _ledger.Requests.FirstOrDefault(x =>
                x.RequestId == requestId.ToString("D") && x.Status == EnrollmentRequestStatus.Pending);
            if (item is null)
            {
                Persist();
                return false;
            }
            item.Status = EnrollmentRequestStatus.Rejected;
            item.DecidedAtUtc = _timeProvider.GetUtcNow();
            item.CsrDerBase64 = "";
            item.ProofSignatureBase64 = "";
            Persist();
            return true;
        }
    }

    public byte[]? GetApprovedCertificateChain(Guid requestId)
    {
        if (requestId == Guid.Empty) return null;
        lock (_gate)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            _ledger = Load();
            ExpireDueRequests();
            var item = _ledger.Requests.FirstOrDefault(x =>
                x.RequestId == requestId.ToString("D") && x.Status == EnrollmentRequestStatus.Approved);
            var result = item?.CertificateChainBase64 is { Length: > 0 } encoded
                ? Convert.FromBase64String(encoded)
                : null;
            Persist();
            return result;
        }
    }

    private Ledger Load()
    {
        if (!File.Exists(_path)) return new Ledger();
        var info = new FileInfo(_path);
        if (info.Length is <= 0 or > MaxStoreBytes)
            throw new InvalidDataException("Enrollment request store size is outside the allowed range.");
        var bytes = File.ReadAllBytes(_path);
        try
        {
            var loaded = JsonSerializer.Deserialize<Ledger>(bytes)
                ?? throw new InvalidDataException("Enrollment request store is empty or invalid.");
            if (loaded.SchemaVersion != SchemaVersion || loaded.Requests is null || loaded.ConsumedNonces is null ||
                loaded.Requests.Count > MaxRequests || loaded.ConsumedNonces.Count > MaxRequests * 2)
                throw new InvalidDataException("Enrollment request store schema or collection size is invalid.");
            var requestIds = new HashSet<string>(StringComparer.Ordinal);
            var nonceHashes = new HashSet<string>(StringComparer.Ordinal);
            foreach (var item in loaded.Requests)
            {
                if (item is null || !Guid.TryParseExact(item.RequestId, "D", out var id) || id == Guid.Empty ||
                    !requestIds.Add(item.RequestId) || !DeviceIdPattern.IsMatch(item.DeviceId ?? "") ||
                    !IsSha256(item.CsrSha256) ||
                    (!string.IsNullOrEmpty(item.SubmissionSha256) && !IsSha256(item.SubmissionSha256)) ||
                    item.CreatedAtUtc == default ||
                    item.ExpiresAtUtc <= item.CreatedAtUtc ||
                    !Enum.IsDefined(item.Status) ||
                    (item.Status == EnrollmentRequestStatus.Approved &&
                     (string.IsNullOrEmpty(item.CertificateChainBase64) || !IsSha256(item.CertificateChainSha256))) ||
                    (item.Status != EnrollmentRequestStatus.Approved &&
                     !string.IsNullOrEmpty(item.CertificateChainBase64)))
                    throw new InvalidDataException("Enrollment request store contains an invalid request record.");
                if (item.Status == EnrollmentRequestStatus.Pending)
                {
                    var csrBytes = ValidateBase64(item.CsrDerBase64, MaxCsrBytes);
                    try
                    {
                        if (Convert.ToHexString(SHA256.HashData(csrBytes)) != item.CsrSha256)
                            throw new InvalidDataException("Enrollment request CSR digest does not match its stored material.");
                    }
                    finally { CryptographicOperations.ZeroMemory(csrBytes); }
                    var proofBytes = ValidateBase64(item.ProofSignatureBase64, MaxProofBytes);
                    CryptographicOperations.ZeroMemory(proofBytes);
                }
                if (item.Status == EnrollmentRequestStatus.Approved)
                {
                    var chainBytes = ValidateBase64(item.CertificateChainBase64, MaxCertificateChainBytes);
                    try
                    {
                        if (Convert.ToHexString(SHA256.HashData(chainBytes)) != item.CertificateChainSha256)
                            throw new InvalidDataException("Approved certificate chain digest does not match its stored material.");
                    }
                    finally { CryptographicOperations.ZeroMemory(chainBytes); }
                }
            }
            foreach (var nonce in loaded.ConsumedNonces)
            {
                if (nonce is null || !IsSha256(nonce.NonceSha256) || nonce.ExpiresAtUtc == default ||
                    !nonceHashes.Add(nonce.NonceSha256))
                    throw new InvalidDataException("Enrollment request store contains an invalid consumed nonce.");
            }
            return loaded;
        }
        catch (JsonException ex)
        {
            throw new InvalidDataException("Enrollment request store JSON is corrupt.", ex);
        }
        finally { CryptographicOperations.ZeroMemory(bytes); }
    }

    private void ExpireDueRequests()
    {
        var now = _timeProvider.GetUtcNow();
        foreach (var item in _ledger.Requests.Where(x =>
                     x.Status == EnrollmentRequestStatus.Pending && now >= x.ExpiresAtUtc))
        {
            item.Status = EnrollmentRequestStatus.Expired;
            item.DecidedAtUtc = now;
            item.CsrDerBase64 = "";
            item.ProofSignatureBase64 = "";
        }
    }

    private void PruneExpiredNonces()
    {
        var now = _timeProvider.GetUtcNow();
        _ledger.ConsumedNonces.RemoveAll(x => now >= x.ExpiresAtUtc);
    }

    private void Persist()
    {
        _ledger.SchemaVersion = SchemaVersion;
        var bytes = JsonSerializer.SerializeToUtf8Bytes(_ledger, JsonOptions);
        if (bytes.Length > MaxStoreBytes)
            throw new InvalidOperationException("Enrollment request store reached its maximum size.");
        var directory = Path.GetDirectoryName(_path)!;
        Directory.CreateDirectory(directory);
        var temp = _path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            using (var stream = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None,
                       4096, FileOptions.WriteThrough))
            {
                stream.Write(bytes);
                stream.Flush(flushToDisk: true);
            }
            File.Move(temp, _path, overwrite: true);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(bytes);
            if (File.Exists(temp)) File.Delete(temp);
        }
    }

    private static string ComputeSubmissionSha256(
        string deviceId, ReadOnlySpan<byte> challengePayload, ReadOnlySpan<byte> csrDer,
        ReadOnlySpan<byte> proofSignature, ReadOnlySpan<byte> challengeNonce)
    {
        using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        var deviceBytes = Encoding.UTF8.GetBytes(deviceId);
        try
        {
            AppendHashPart(hash, deviceBytes);
            AppendHashPart(hash, challengePayload);
            AppendHashPart(hash, csrDer);
            AppendHashPart(hash, proofSignature);
            AppendHashPart(hash, challengeNonce);
            return Convert.ToHexString(hash.GetHashAndReset());
        }
        finally { CryptographicOperations.ZeroMemory(deviceBytes); }
    }

    private static void AppendHashPart(IncrementalHash hash, ReadOnlySpan<byte> value)
    {
        Span<byte> length = stackalloc byte[4];
        BinaryPrimitives.WriteInt32BigEndian(length, value.Length);
        hash.AppendData(length);
        hash.AppendData(value);
    }

    private static bool FixedTimeHexEquals(string expected, string actual)
    {
        try
        {
            var left = Convert.FromHexString(expected);
            var right = Convert.FromHexString(actual);
            try { return left.Length == right.Length && CryptographicOperations.FixedTimeEquals(left, right); }
            finally
            {
                CryptographicOperations.ZeroMemory(left);
                CryptographicOperations.ZeroMemory(right);
            }
        }
        catch (FormatException) { return false; }
    }

    private static EnrollmentRequestSnapshot Snapshot(StoredRequest item) =>
        new(Guid.Parse(item.RequestId), item.DeviceId, item.CsrSha256,
            item.CreatedAtUtc, item.ExpiresAtUtc, item.Status,
            item.CertificateChainSha256, item.DecidedAtUtc);

    private static bool IsSha256(string? value) =>
        value is { Length: 64 } && value.All(Uri.IsHexDigit) && value == value.ToUpperInvariant();

    private static byte[] ValidateBase64(string? value, int maxBytes)
    {
        if (string.IsNullOrEmpty(value)) throw new InvalidDataException("Enrollment store contains missing encoded material.");
        byte[] decoded;
        try { decoded = Convert.FromBase64String(value); }
        catch (FormatException ex) { throw new InvalidDataException("Enrollment store contains invalid base64.", ex); }
        if (decoded.Length is 0 || decoded.Length > maxBytes)
        {
            CryptographicOperations.ZeroMemory(decoded);
            throw new InvalidDataException("Enrollment store contains material outside its size limit.");
        }
        return decoded;
    }

    private sealed class Ledger
    {
        public int SchemaVersion { get; set; } = EnrollmentRequestStore.SchemaVersion;
        public List<StoredRequest> Requests { get; set; } = new();
        public List<ConsumedNonce> ConsumedNonces { get; set; } = new();
    }

    private sealed class StoredRequest
    {
        public string RequestId { get; set; } = "";
        public string DeviceId { get; set; } = "";
        public string ChallengePayloadBase64 { get; set; } = "";
        public string CsrDerBase64 { get; set; } = "";
        public string ProofSignatureBase64 { get; set; } = "";
        public string CsrSha256 { get; set; } = "";
        public string SubmissionSha256 { get; set; } = "";
        public DateTimeOffset CreatedAtUtc { get; set; }
        public DateTimeOffset ExpiresAtUtc { get; set; }
        public EnrollmentRequestStatus Status { get; set; }
        public string? CertificateChainBase64 { get; set; }
        public string? CertificateChainSha256 { get; set; }
        public DateTimeOffset? DecidedAtUtc { get; set; }
    }

    private sealed class ConsumedNonce
    {
        public string NonceSha256 { get; set; } = "";
        public DateTimeOffset ExpiresAtUtc { get; set; }
    }
}

internal sealed record EnrollmentRequestSnapshot(
    Guid RequestId, string DeviceId, string CsrSha256,
    DateTimeOffset CreatedAtUtc, DateTimeOffset ExpiresAtUtc,
    EnrollmentRequestStatus Status, string? CertificateChainSha256,
    DateTimeOffset? DecidedAtUtc);

internal sealed record EnrollmentPendingMaterial(
    Guid RequestId, string DeviceId, byte[] ChallengePayload, byte[] CsrDer,
    byte[] ProofSignature, string CsrSha256, DateTimeOffset ExpiresAtUtc);
