package com.atoz.reader.transfer

/** 内嵌上传页面：所有 CSS/JS 内联，无任何外链资源。 */
object UploadPage {
    val HTML: String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>隔空传书</title>
<style>
  * { box-sizing: border-box; }
  body { margin: 0; padding: 0; background: #F7F1E3; color: #3A2A18;
         font-family: -apple-system, "Segoe UI", "Microsoft YaHei", "PingFang SC", sans-serif; }
  .wrap { max-width: 720px; margin: 0 auto; padding: 28px 20px 48px; }
  h1 { font-size: 26px; margin: 0 0 6px; }
  h2 { font-size: 16px; margin: 0 0 10px; }
  .hint { color: #6B5236; font-size: 14px; line-height: 1.6; margin: 0 0 18px; }
  .drop { border: 2px dashed #C49A63; border-radius: 12px; background: #FBF7EC;
          padding: 34px 16px; text-align: center; transition: background .15s, border-color .15s; }
  .drop.over { background: #F5E6C8; border-color: #7A4E24; }
  .dropText { font-size: 15px; line-height: 1.9; color: #3A2A18; }
  button { cursor: pointer; border: none; border-radius: 8px; padding: 9px 18px;
           font-size: 14px; background: #3A2A18; color: #F7F1E3; }
  button:hover { background: #563F26; }
  button:disabled { background: #B9A78E; cursor: default; }
  #choose { margin-top: 8px; }
  .box { margin-top: 20px; background: #FFFFFF; border-radius: 10px; padding: 16px;
         box-shadow: 0 1px 4px rgba(58, 42, 24, .12); }
  .hidden { display: none !important; }
  ul { list-style: none; margin: 0; padding: 0; }
  #queue li { padding: 10px 0; border-bottom: 1px solid #EFE6D2; }
  #queue li:last-child { border-bottom: none; }
  .name { font-size: 14px; word-break: break-all; margin-bottom: 6px; }
  .bar { height: 6px; background: #EFE6D2; border-radius: 3px; overflow: hidden; margin-bottom: 5px; }
  .fill { height: 6px; width: 0; background: #7A4E24; transition: width .1s linear; }
  .status { font-size: 12px; color: #6B5236; }
  .status.ok { color: #2E7D32; }
  .status.error { color: #C62828; }
  #doneList li { padding: 6px 0; font-size: 14px; border-bottom: 1px solid #EFE6D2; }
  #doneList li:last-child { border-bottom: none; }
  .finish { margin-top: 20px; background: #FFFFFF; border-radius: 10px; padding: 16px;
            box-shadow: 0 1px 4px rgba(58, 42, 24, .12); display: flex; align-items: center;
            justify-content: space-between; gap: 12px; }
  .countdown { font-size: 14px; color: #6B5236; }
  .stopped { margin-top: 20px; padding: 16px; border-radius: 10px; background: #EFE6D2;
             font-size: 14px; color: #3A2A18; text-align: center; }
</style>
</head>
<body>
<div class="wrap">
  <h1>隔空传书</h1>
  <p class="hint">把 .txt 或 .epub 文件拖到下方区域，或点击“选择文件”。可一次选择多个，页面会逐个上传并显示进度；单个文件不超过 1GB，非 .txt / .epub 文件会被拒绝，同名文件会自动改名（不覆盖）。</p>
  <div id="drop" class="drop">
    <input id="picker" type="file" accept=".txt,.epub,text/plain,application/epub+zip" multiple hidden>
    <div class="dropText">把 .txt / .epub 文件拖到这里<br><button id="choose" type="button">选择文件</button></div>
  </div>
  <div id="queueWrap" class="box hidden">
    <h2>上传队列</h2>
    <ul id="queue"></ul>
  </div>
  <div id="doneWrap" class="box hidden">
    <h2>已完成</h2>
    <ul id="doneList"></ul>
  </div>
  <div id="finishWrap" class="finish hidden">
    <div id="countdown" class="countdown"></div>
    <button id="finishBtn" type="button">完成</button>
  </div>
  <div id="stopped" class="stopped hidden">传输已结束，可以关闭此页面。</div>
</div>
<script>
(function () {
  var pending = [];
  var active = false;
  var countdownTimer = null;
  var remaining = 60;
  var stopped = false;
  var drop = document.getElementById('drop');
  var picker = document.getElementById('picker');
  var choose = document.getElementById('choose');
  var queueWrap = document.getElementById('queueWrap');
  var queueEl = document.getElementById('queue');
  var doneWrap = document.getElementById('doneWrap');
  var doneList = document.getElementById('doneList');
  var finishWrap = document.getElementById('finishWrap');
  var countdownEl = document.getElementById('countdown');
  var finishBtn = document.getElementById('finishBtn');
  var stoppedEl = document.getElementById('stopped');

  choose.addEventListener('click', function (e) { e.preventDefault(); picker.click(); });
  picker.addEventListener('change', function () { addFiles(picker.files); picker.value = ''; });
  drop.addEventListener('dragover', function (e) { e.preventDefault(); drop.classList.add('over'); });
  drop.addEventListener('dragleave', function () { drop.classList.remove('over'); });
  drop.addEventListener('drop', function (e) {
    e.preventDefault();
    drop.classList.remove('over');
    if (e.dataTransfer && e.dataTransfer.files) addFiles(e.dataTransfer.files);
  });

  function addFiles(fileList) {
    if (stopped) return;
    if (!fileList || fileList.length === 0) return;
    stopCountdown();
    for (var i = 0; i < fileList.length; i++) {
      var file = fileList[i];
      var name = file.name || '';
      var lower = name.toLowerCase();
      var validExt = (lower.length > 4 && lower.slice(-4) === '.txt') ||
        (lower.length > 5 && lower.slice(-5) === '.epub');
      if (!validExt) {
        addRow(name, '仅支持 .txt / .epub 文件', 'error');
        continue;
      }
      if (file.size > 1073741824) {
        addRow(name, '文件超过 1GB 上限', 'error');
        continue;
      }
      pending.push(file);
      addRow(name, '等待上传', 'wait');
    }
    if (!active) uploadNext();
  }

  function addRow(name, status, cls) {
    queueWrap.classList.remove('hidden');
    var li = document.createElement('li');
    var title = document.createElement('div');
    title.className = 'name';
    title.textContent = name;
    var bar = document.createElement('div');
    bar.className = 'bar';
    var fill = document.createElement('div');
    fill.className = 'fill';
    bar.appendChild(fill);
    var st = document.createElement('div');
    st.className = 'status ' + cls;
    st.textContent = status;
    li.appendChild(title);
    li.appendChild(bar);
    li.appendChild(st);
    queueEl.appendChild(li);
    return { fill: fill, status: st };
  }

  function uploadNext() {
    if (stopped) { active = false; return; }
    if (pending.length === 0) { active = false; updateFinish(); return; }
    active = true;
    var file = pending.shift();
    var row = addRow(file.name, '上传中 0%', 'wait');
    var xhr = new XMLHttpRequest();
    xhr.open('POST', '/upload?name=' + encodeURIComponent(file.name), true);
    xhr.upload.onprogress = function (e) {
      if (e.lengthComputable && e.total > 0) {
        var pct = Math.floor(e.loaded * 100 / e.total);
        row.fill.style.width = pct + '%';
        row.status.textContent = '上传中 ' + pct + '%';
      }
    };
    xhr.onload = function () {
      if (xhr.status === 200) {
        var info = null;
        try { info = JSON.parse(xhr.responseText); } catch (err) {}
        row.fill.style.width = '100%';
        row.status.className = 'status ok';
        row.status.textContent = '已完成';
        doneWrap.classList.remove('hidden');
        var li = document.createElement('li');
        var finalName = info && info.name ? info.name : file.name;
        li.textContent = finalName + '（' + formatSize(file.size) + '）';
        doneList.appendChild(li);
      } else {
        row.status.className = 'status error';
        row.status.textContent = '失败：' + errorText(xhr.status);
      }
      uploadNext();
    };
    xhr.onerror = function () {
      row.status.className = 'status error';
      row.status.textContent = '失败：网络错误或服务已关闭';
      uploadNext();
    };
    xhr.send(file);
  }

  function errorText(status) {
    if (status === 400) return '文件名不合法或不是 .txt / .epub 文件（400）';
    if (status === 411) return '缺少文件长度（411）';
    if (status === 413) return '文件超过 1GB 上限（413）';
    if (status === 500) return '服务端写入失败（500）';
    return 'HTTP ' + status;
  }

  function formatSize(n) {
    if (n < 1024) return n + ' B';
    if (n < 1048576) return (n / 1024).toFixed(1) + ' KB';
    return (n / 1048576).toFixed(2) + ' MB';
  }

  function updateFinish() {
    if (stopped) return;
    if (active || pending.length > 0) { stopCountdown(); return; }
    if (queueEl.children.length === 0) return;
    startCountdown();
  }

  function startCountdown() {
    if (countdownTimer !== null) return;
    finishWrap.classList.remove('hidden');
    remaining = 60;
    renderCountdown();
    countdownTimer = setInterval(function () {
      remaining -= 1;
      renderCountdown();
      if (remaining <= 0) finish();
    }, 1000);
  }

  function renderCountdown() {
    countdownEl.textContent = remaining > 0 ? (remaining + ' 秒后自动关闭上传服务') : '正在关闭…';
  }

  function stopCountdown() {
    if (countdownTimer !== null) { clearInterval(countdownTimer); countdownTimer = null; }
    if (!stopped) finishWrap.classList.add('hidden');
  }

  function finish() {
    if (stopped) return;
    stopped = true;
    if (countdownTimer !== null) { clearInterval(countdownTimer); countdownTimer = null; }
    finishWrap.classList.add('hidden');
    stoppedEl.classList.remove('hidden');
    var xhr = new XMLHttpRequest();
    xhr.open('POST', '/done', true);
    xhr.onload = function () {};
    xhr.onerror = function () {};
    try { xhr.send(); } catch (err) {}
  }

  finishBtn.addEventListener('click', finish);
})();
</script>
</body>
</html>
""".trimIndent()
}
