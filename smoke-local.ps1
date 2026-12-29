param(
 [string]$BaseUrl='http://localhost:8091/api',
 [ValidateSet('JAVA_SECOND_LARGEST','JAVA_PALINDROME','JAVA_ARRAY_SUM','JAVA_BALANCED_DELIMITERS','JAVA_ROTATE_RIGHT','JAVA_RUN_LENGTH_ENCODE')]
 [string]$TaskType='JAVA_SECOND_LARGEST'
)
$ErrorActionPreference='Stop'
$models=Invoke-RestMethod "$BaseUrl/models"
$models | Format-Table id,name,local,enabled
$prompts=@{
 JAVA_SECOND_LARGEST='Return Java class Candidate only. Find second-largest distinct integer; handle duplicates and Integer.MIN_VALUE; throw IllegalArgumentException if fewer than two distinct values.'
 JAVA_PALINDROME='Return Java class Candidate only. Compare a string as an exact case-sensitive UTF-16 palindrome; empty is true and null throws IllegalArgumentException.'
 JAVA_ARRAY_SUM='Return Java class Candidate only. Sum all ints into long; empty is zero and null throws IllegalArgumentException.'
 JAVA_BALANCED_DELIMITERS='Return Java class Candidate only. Check properly nested (), [] and {}; ignore other characters; null throws IllegalArgumentException.'
 JAVA_ROTATE_RIGHT='Return Java class Candidate only. Return a new array rotated right by k; support empty arrays and k greater than length; reject null and negative k.'
 JAVA_RUN_LENGTH_ENCODE='Return Java class Candidate only. Encode each run of UTF-16 chars as the character followed by the decimal count; null throws IllegalArgumentException.'
}
$body=@{taskType=$TaskType;difficulty='EASY';preference='QUALITY';privacyMode='OFFLINE';prompt=$prompts[$TaskType];maxTokens=10000;maxAttempts=2;timeoutMs=120000}|ConvertTo-Json
$r=Invoke-RestMethod "$BaseUrl/workflows" -Method Post -ContentType 'application/json' -Headers @{'Idempotency-Key'=[guid]::NewGuid().ToString()} -Body $body
Write-Host "Live workflow ID: $($r.id)"
for($i=0;$i -lt 65;$i++){
 Start-Sleep 2
 $s=Invoke-RestMethod "$BaseUrl/workflows/$($r.id)"
 if($s.status -in 'COMPLETED','PARTIAL','FAILED','CANCELLED','INTERRUPTED'){
  $s | ConvertTo-Json -Depth 8
  if($s.simulated){throw 'Not a live test'}
  if($s.status -ne 'COMPLETED'){throw "Live verification not completed: $($s.status)"}
  return
 }
}
throw 'Live workflow polling timed out'
