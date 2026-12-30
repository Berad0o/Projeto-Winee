# Monta o Winee-Celular.apk, o aplicativo para os outros celulares. Uso: .\construir.ps1  (-Instalar para mandar pelo cabo)
param([switch]$Instalar)
$ErrorActionPreference = 'Stop'
$app = $PSScriptRoot
$fer = Join-Path (Split-Path $app) 'Ferramentas Android'
$bt = Join-Path $fer 'sdk\build-tools\android-15'
$jar = Join-Path $fer 'sdk\platform-35\android-35\android.jar'
$adb = Join-Path $fer 'sdk\platform-tools\platform-tools\adb.exe'
$out = Join-Path $app 'build'
function Test-Exit($what) { if ($LASTEXITCODE -ne 0) { throw "$what falhou ($LASTEXITCODE)" } }

New-Item -ItemType Directory $out -Force | Out-Null
foreach ($d in 'classes', 'dex', 'gen', 'comum') {
    if (Test-Path "$out\$d") { Remove-Item "$out\$d" -Recurse -Force -Confirm:$false }
    New-Item -ItemType Directory "$out\$d" -Force | Out-Null
}

# O que é igual no Cérebro vem de lá, para nunca ficar diferente.
$cerebro = @("$(Split-Path $app)\Winee Android", "$(Split-Path $app)\celular") | Where-Object { Test-Path $_ } | Select-Object -First 1
$utf8 = New-Object Text.UTF8Encoding $false
foreach ($f in 'Wire', 'Ears', 'Orb', 'Echo', 'Skin', 'ModeButton', 'Panels', 'Reminders', 'Pass', 'News') {
    $t = [IO.File]::ReadAllText("$cerebro\src\com\winee\brain\$f.java").Replace('package com.winee.brain;', 'package com.winee.app;')
    [IO.File]::WriteAllText("$out\comum\$f.java", $t, $utf8)
}

& "$bt\aapt2.exe" compile --dir "$app\res" -o "$out\res.zip"; Test-Exit 'aapt2 compile'
& "$bt\aapt2.exe" link -I $jar --manifest "$app\AndroidManifest.xml" --java "$out\gen" -o "$out\base.apk" "$out\res.zip"; Test-Exit 'aapt2 link'
$src = @(Get-ChildItem "$app\src", "$out\gen", "$out\comum" -Recurse -Filter *.java | ForEach-Object { '"' + $_.FullName.Replace('\', '/') + '"' })
[IO.File]::WriteAllLines("$out\fontes.txt", $src)
& javac --release 17 -encoding UTF-8 -nowarn -Xlint:-options -cp $jar -d "$out\classes" "@$out\fontes.txt"; Test-Exit 'javac'
& java -m jdk.jartool/sun.tools.jar.Main cf "$out\app.jar" -C "$out\classes" .; Test-Exit 'jar'
& java -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib $jar --output "$out\dex" "$out\app.jar"; Test-Exit 'd8'
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open("$out\base.apk", 'Update')
try { foreach ($f in Get-ChildItem "$out\dex" -Filter *.dex) { [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $f.FullName, $f.Name) } }
finally { $zip.Dispose() }

# A chave deste aplicativo é outra: sem ela não dá para atualizar por cima do que já foi instalado.
$ks = Join-Path $app 'winee-celular.keystore'
if (-not (Test-Path $ks)) {
    & java -m java.base/sun.security.tools.keytool.Main -genkeypair -keystore $ks -storepass winee-local -alias winee -keyalg RSA -keysize 2048 -validity 20000 -dname 'CN=Winee'; Test-Exit 'keytool'
}
& "$bt\zipalign.exe" -f -p 4 "$out\base.apk" "$out\alinhado.apk"; Test-Exit 'zipalign'
& java -jar "$bt\lib\apksigner.jar" sign --ks $ks --ks-pass pass:winee-local --out "$app\Winee-Celular.apk" "$out\alinhado.apk"; Test-Exit 'apksigner'
& java -jar "$bt\lib\apksigner.jar" verify "$app\Winee-Celular.apk"; Test-Exit 'verificação'
"Winee-Celular.apk pronto: $([math]::Round((Get-Item "$app\Winee-Celular.apk").Length / 1KB)) KB"
if ($Instalar) { & $adb install -r "$app\Winee-Celular.apk"; Test-Exit 'instalação' }
