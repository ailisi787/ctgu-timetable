package cn.ctgu.timetable.school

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
