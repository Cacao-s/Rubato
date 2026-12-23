# 產生 Google Play 上傳金鑰，並寫本機 android/keystore.properties（不進 git）
# 用法：在「看得到的」PowerShell 視窗執行，密碼由使用者自己輸入，不經過 Claude
#   pwsh tools/scripts/create-upload-key.ps1 [-AndroidTools D:\git\Android]
param([string]$AndroidTools = 'D:\git\Android')
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$keyDir = Join-Path $AndroidTools 'keys'
$keyFile = Join-Path $keyDir 'rubato-upload.jks'
$props = Join-Path $root 'android\keystore.properties'
$keytool = Join-Path $AndroidTools 'jdk17\bin\keytool.exe'

if (Test-Path $keyFile) { Write-Host "金鑰已存在：$keyFile，不覆蓋。" -ForegroundColor Yellow; exit 1 }
New-Item -ItemType Directory -Force $keyDir | Out-Null

Write-Host '=== Rubato 上傳金鑰 ===' -ForegroundColor Cyan
Write-Host '請想一組密碼（至少 6 個字），等一下要輸入 2 次。請存進密碼管理器，弄丟就無法更新 App。'
$p1 = Read-Host '密碼' -AsSecureString
$p2 = Read-Host '再輸入一次' -AsSecureString
$plain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR([Runtime.InteropServices.Marshal]::SecureStringToBSTR($p1))
$check = [Runtime.InteropServices.Marshal]::PtrToStringBSTR([Runtime.InteropServices.Marshal]::SecureStringToBSTR($p2))
if ($plain -ne $check) { Write-Host '兩次不一樣，請重新執行。' -ForegroundColor Red; Read-Host '按 Enter 關閉'; exit 1 }
if ($plain.Length -lt 6) { Write-Host '至少 6 個字，請重新執行。' -ForegroundColor Red; Read-Host '按 Enter 關閉'; exit 1 }
# Gradle 用 Java Properties 讀 keystore.properties：檔案當 ISO-8859-1 讀、反斜線是跳脫字元。
# 中文或全形字會讀錯，和金鑰裡的密碼對不上，所以只收半形可列印字元；反斜線寫檔時再跳脫。
if ($plain -cmatch '[^\x21-\x7E]') { Write-Host '密碼只能用英文字母、數字和半形符號，不能有空白、中文或全形字，請重新執行。' -ForegroundColor Red; Read-Host '按 Enter 關閉'; exit 1 }

$env:RUBATO_KS_PASS = $plain
& $keytool -genkeypair -keystore $keyFile -storetype PKCS12 -alias upload -keyalg RSA -keysize 2048 -validity 10000 `
    -dname 'CN=adaruru, O=Rubato, C=TW' -storepass:env RUBATO_KS_PASS -keypass:env RUBATO_KS_PASS
$code = $LASTEXITCODE
Remove-Item Env:RUBATO_KS_PASS
if ($code -ne 0) { Write-Host '產生失敗。' -ForegroundColor Red; Read-Host '按 Enter 關閉'; exit $code }

$propPass = $plain -replace '\\', '\\'
@"
storeFile=$($keyFile -replace '\\', '/')
storePassword=$propPass
keyAlias=upload
keyPassword=$propPass
"@ | Set-Content -Encoding UTF8 $props

Write-Host "完成：金鑰 $keyFile；設定 $props（已被 git 忽略）" -ForegroundColor Green
Read-Host '按 Enter 關閉'
