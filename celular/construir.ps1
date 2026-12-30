# Monta o Winee.apk sem Android Studio. Uso: .\construir.ps1  (-Instalar para mandar ao celular no cabo)
param([switch]$Instalar)
$ErrorActionPreference = 'Stop'
$app = $PSScriptRoot
$claude = Split-Path $app
$fer = Join-Path $claude 'Ferramentas Android'
$bt = Join-Path $fer 'sdk\build-tools\android-15'
$jar = Join-Path $fer 'sdk\platform-35\android-35\android.jar'
$adb = Join-Path $fer 'sdk\platform-tools\platform-tools\adb.exe'
$out = Join-Path $app 'build'
function Test-Exit($what) { if ($LASTEXITCODE -ne 0) { throw "$what falhou ($LASTEXITCODE)" } }

New-Item -ItemType Directory $out -Force | Out-Null
foreach ($d in 'classes', 'dex', 'pkg', 'gen') {
    if (Test-Path "$out\$d") { Remove-Item "$out\$d" -Recurse -Force -Confirm:$false }
    New-Item -ItemType Directory "$out\$d" -Force | Out-Null
}

# Recursos e manifesto
& "$bt\aapt2.exe" compile --dir "$app\res" -o "$out\res.zip"; Test-Exit 'aapt2 compile'
& "$bt\aapt2.exe" link -I $jar --manifest "$app\AndroidManifest.xml" --java "$out\gen" -o "$out\base.apk" "$out\res.zip"; Test-Exit 'aapt2 link'

# Java -> dex
$libs = @("$fer\libs\Java-WebSocket-1.6.1.jar", "$fer\libs\slf4j-api-2.0.20.jar", "$fer\libs\jna\classes.jar", "$fer\libs\vosk\classes.jar")
$src = @(Get-ChildItem "$app\src", "$out\gen" -Recurse -Filter *.java | ForEach-Object { '"' + $_.FullName.Replace('\', '/') + '"' })
[IO.File]::WriteAllLines("$out\fontes.txt", $src)
& javac --release 17 -encoding UTF-8 -nowarn -Xlint:-options -cp (($libs + $jar) -join ';') -d "$out\classes" "@$out\fontes.txt"; Test-Exit 'javac'
& java -m jdk.jartool/sun.tools.jar.Main cf "$out\app.jar" -C "$out\classes" .; Test-Exit 'jar'
& java -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 29 --lib $jar --output "$out\dex" $libs "$out\app.jar"; Test-Exit 'd8'

# Dex, bibliotecas nativas e o modelo de voz (o mesmo do PC)
Copy-Item "$out\dex\*.dex" "$out\pkg"
foreach ($abi in 'arm64-v8a', 'armeabi-v7a') {
    New-Item -ItemType Directory "$out\pkg\lib\$abi" -Force | Out-Null
    Copy-Item "$fer\libs\vosk\jni\$abi\*.so", "$fer\libs\jna\jni\$abi\*.so" "$out\pkg\lib\$abi"
}
New-Item -ItemType Directory "$out\pkg\assets" -Force | Out-Null
$voz = @(Get-ChildItem $claude -Directory | ForEach-Object { Join-Path $_.FullName 'voz_local\modelo\vosk-model-small-en-us-0.15' } | Where-Object { Test-Path $_ })
if (-not $voz) { throw 'Não achei o modelo de voz na pasta da Winee do PC' }
Copy-Item $voz[0] "$out\pkg\assets\modelo" -Recurse
Copy-Item (Join-Path (Split-Path $voz[0]) 'vosk-model-small-pt-0.3') "$out\pkg\assets\modelo-pt" -Recurse
# Quem está falando (Voices.java): a biblioteca sherpa-onnx e o modelo, só para celulares de 64 bits
Copy-Item "$fer\libs\sherpa\jni\arm64-v8a\*.so" "$out\pkg\lib\arm64-v8a"
New-Item -ItemType Directory "$out\pkg\assets\modelo-voz" -Force | Out-Null
Copy-Item "$fer\libs\sherpa\voz.onnx" "$out\pkg\assets\modelo-voz"
# O aplicativo dos outros celulares vai junto, para o Cérebro passar por Bluetooth. Monte aquele antes deste.
$outro = @("$claude\Winee Celular\Winee-Celular.apk", "$claude\aplicativo\Winee-Celular.apk") | Where-Object { Test-Path $_ } | Select-Object -First 1
if ($outro) {
    Copy-Item $outro "$out\pkg\assets\Winee-Celular.apk"
    Copy-Item (Join-Path (Split-Path $outro) 'res\raw\novidades.txt') "$out\pkg\assets"      # as notas da atualização
} else { 'Aviso: sem o Winee-Celular.apk, este Cérebro não instala a Winee em outros celulares.' }
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open("$out\base.apk", 'Update')
try {
    foreach ($f in Get-ChildItem "$out\pkg" -Recurse -File) {
        $name = $f.FullName.Substring("$out\pkg\".Length).Replace('\', '/')
        [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $f.FullName, $name, 'Fastest')
    }
} finally { $zip.Dispose() }

# Assinatura: a chave fica fora do backup de ninguém; sem ela não dá para atualizar o app por cima.
$ks = Join-Path $app 'winee.keystore'
if (-not (Test-Path $ks)) {
    & java -m java.base/sun.security.tools.keytool.Main -genkeypair -keystore $ks -storepass winee-local -alias winee -keyalg RSA -keysize 2048 -validity 20000 -dname 'CN=Winee'; Test-Exit 'keytool'
}
& "$bt\zipalign.exe" -f -p 4 "$out\base.apk" "$out\alinhado.apk"; Test-Exit 'zipalign'
& java -jar "$bt\lib\apksigner.jar" sign --ks $ks --ks-pass pass:winee-local --out "$app\Winee.apk" "$out\alinhado.apk"; Test-Exit 'apksigner'
& java -jar "$bt\lib\apksigner.jar" verify "$app\Winee.apk"; Test-Exit 'verificação'
"Winee.apk pronto: $([math]::Round((Get-Item "$app\Winee.apk").Length / 1MB)) MB"
if ($Instalar) { & $adb install -r "$app\Winee.apk"; Test-Exit 'instalação' }
