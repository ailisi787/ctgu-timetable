package cn.ctgu.timetable.school

import android.net.Uri

/** 严格校验域名是否为目标域或其子域，避免 `evilctgu.edu.cn` 绕过后缀匹配。 */
internal fun isAllowedHost(host: String?, vararg allowedDomains: String): Boolean {
    val normalized = host?.trim()?.trimEnd('.')?.lowercase() ?: return false
    if (normalized.isEmpty()) return false
    return allowedDomains.any { domain ->
        val d = domain.trim().lowercase()
        normalized == d || normalized.endsWith(".$d")
    }
}

/**
 * 只有学校统一身份认证的 HTTPS 登录页才允许自动填充。
 * 不能按 URL 子串判断：jwapp 的 dbLogin 是 HTTP 页面，查询串里带 "cas" 的
 * 普通页面也不应该拿到密码。严格限制到 ids.ctgu.edu.cn 的 /authserver/login。
 */
internal fun isAutoFillPage(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase() ?: return false
    val path = uri.path.orEmpty()
    return host == "ids.ctgu.edu.cn" && path.contains("/authserver/login", ignoreCase = true)
}

/** 把任意字符串安全地转成 JS 字符串字面量（只用于本机登录页填充，不写日志）。 */
internal fun jsStringLiteral(value: String): String = buildString {
    append('"')
    value.forEach { c ->
        when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }
    append('"')
}

/**
 * 学校 CAS / 教务登录页的自动填充脚本：填入学号密码，并尽量点击登录按钮。
 * 如果页面需要验证码或页面结构不同，脚本会安静地什么也不做，用户可以手动登录。
 */
internal fun buildAutoFillScript(username: String, password: String): String {
    val user = jsStringLiteral(username)
    val pass = jsStringLiteral(password)
    return """(function(){try{
var u=$user,p=$pass;
var user=document.querySelector('input[name="username"],#username,input[type="text"]');
var pass=document.querySelector('input[name="password"],#password,input[type="password"]');
if(!user||!pass)return;
user.value=u;user.dispatchEvent(new Event('input',{bubbles:true}));user.dispatchEvent(new Event('change',{bubbles:true}));
pass.value=p;pass.dispatchEvent(new Event('input',{bubbles:true}));pass.dispatchEvent(new Event('change',{bubbles:true}));
var btn=document.querySelector('button[name="submit"],#submit,button[type="submit"],input[type="submit"],.btn-submit,.login-btn');
if(btn){btn.click();}
}catch(e){}})();"""
}

/**
 * 隐藏预热页用的无感自动填充脚本：若登录页出现了可见验证码或登录失败报错，
 * 安静退出，避免在后台死循环提交导致账号锁定，把验证码交给可见网页处理。
 */
internal fun buildSilentAutoFillScript(username: String, password: String): String {
    val user = jsStringLiteral(username)
    val pass = jsStringLiteral(password)
    return """(function(){try{
var u=$user,p=$pass;
var vis=function(el){return !!(el&&(el.offsetWidth>0||el.offsetHeight>0||el.getClientRects().length));};
var cap=document.querySelector('input[name="captcha"],#captchaResponse,input[id*="captcha" i],input[name*="captcha" i]');
if(vis(cap))return;
var err=document.querySelector('#msg.errors,#errormsg,.auth_error,#formErrorTip,.errors');
if(vis(err)&&(err.innerText||'').trim().length>0)return;
var bs=document.querySelectorAll('input[type="checkbox"]');
for(var i=0;i<bs.length;i++){
  var b=bs[i],id=b.id||'',name=b.name||'';
  var lab=id?document.querySelector('label[for="'+id+'"]'):null;
  var txt=((lab&&lab.innerText)||(b.parentElement&&b.parentElement.innerText)||'');
  if(/remember|记住|免登录|自动登录|一周|7天/i.test((id+' '+name+' '+txt))&&!b.checked){b.click();}
}
var user=document.querySelector('input[name="username"],#username,input[type="text"]');
var pass=document.querySelector('input[name="password"],#password,input[type="password"]');
if(!user||!pass)return;
user.value=u;user.dispatchEvent(new Event('input',{bubbles:true}));user.dispatchEvent(new Event('change',{bubbles:true}));
pass.value=p;pass.dispatchEvent(new Event('input',{bubbles:true}));pass.dispatchEvent(new Event('change',{bubbles:true}));
var btn=document.querySelector('button[name="submit"],#submit,button[type="submit"],input[type="submit"],.btn-submit,.login-btn');
if(btn){btn.click();}
}catch(e){}})();"""
}
