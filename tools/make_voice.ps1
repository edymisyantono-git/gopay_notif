# Records the Indonesian voice clips (res/raw/v_*.wav) with a Windows voice, offline.
# Needs the Windows Indonesian text-to-speech voice ("Microsoft Andika"):
#   Settings > Time & language > Speech > Add voices > Indonesian
# Run from the repo root:  powershell -ExecutionPolicy Bypass -File tools\make_voice.ps1
# Then:                     python -I tools\make_voice.py   (trims silence, normalises, writes res/raw)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $root 'tools\voice_src'
New-Item -ItemType Directory -Force $out | Out-Null

# token -> what to say. Keep in sync with VoiceClips.ALL.
$phrases = [ordered]@{
    pembayaran_diterima  = 'Pembayaran diterima'
    rupiah               = 'rupiah'
    terima_kasih         = 'Terima kasih.'
    tes_speaker_berhasil = 'Tes speaker berhasil.'
    nomor_antrian        = 'Nomor antrian'
    pesanan_siap         = 'pesanan siap.'
    nol = 'nol'; satu = 'satu'; dua = 'dua'; tiga = 'tiga'; empat = 'empat'; lima = 'lima'
    enam = 'enam'; tujuh = 'tujuh'; delapan = 'delapan'; sembilan = 'sembilan'
    sepuluh = 'sepuluh'; sebelas = 'sebelas'; belas = 'belas'; puluh = 'puluh'
    seratus = 'seratus'; ratus = 'ratus'; seribu = 'seribu'; ribu = 'ribu'
    juta = 'juta'; miliar = 'miliar'; triliun = 'triliun'
}

Add-Type -AssemblyName System.Runtime.WindowsRuntime
[void][Windows.Media.SpeechSynthesis.SpeechSynthesizer, Windows.Media.SpeechSynthesis, ContentType = WindowsRuntime]
[void][Windows.Storage.Streams.DataReader, Windows.Storage.Streams, ContentType = WindowsRuntime]
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
} | Select-Object -First 1
function Wait-Op($op, [Type]$type) {
    $t = $asTask.MakeGenericMethod($type).Invoke($null, @($op)); $t.Wait(); $t.Result
}

$synth = New-Object Windows.Media.SpeechSynthesis.SpeechSynthesizer
$voice = [Windows.Media.SpeechSynthesis.SpeechSynthesizer]::AllVoices | Where-Object { $_.Language -like 'id-*' } | Select-Object -First 1
if ($null -eq $voice) { throw 'No Indonesian Windows voice installed (Settings > Time & language > Speech > Add voices).' }
$synth.Voice = $voice
Write-Host "Voice: $($voice.DisplayName)"

foreach ($k in $phrases.Keys) {
    # Number words a little faster so a joined amount flows like one sentence.
    $rate = if ($k -in 'pembayaran_diterima', 'terima_kasih', 'tes_speaker_berhasil', 'nomor_antrian', 'pesanan_siap') { '0%' } else { '+12%' }
    $ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='id-ID'><prosody rate='$rate'>$($phrases[$k])</prosody></speak>"
    $stream = Wait-Op ($synth.SynthesizeSsmlToStreamAsync($ssml)) ([Windows.Media.SpeechSynthesis.SpeechSynthesisStream])
    $reader = New-Object Windows.Storage.Streams.DataReader($stream.GetInputStreamAt(0))
    $n = [uint32]$stream.Size
    [void](Wait-Op ($reader.LoadAsync($n)) ([uint32]))
    $bytes = New-Object byte[] $n
    $reader.ReadBytes($bytes)
    [IO.File]::WriteAllBytes((Join-Path $out "$k.wav"), $bytes)
    Write-Host "$k.wav"
}
