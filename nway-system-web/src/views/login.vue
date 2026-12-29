<template>
    <div class="login_bg">
        <div class="login_area">
            <div style="margin-bottom: 10px;font-size: 30px;margin-top: -50px;">
                统一工作台
            </div>
            <div v-if="loginType == 'domain'">
                <div style="margin-right: 32px;">
                    <i class="icon32 icon_user icon_login"></i>
                    <input id="loginName" v-model="loginName" class="input" autofocus>
                </div>
                <div style="margin-right: 32px;">
                    <i class="icon32 icon_pwd icon_login"></i>
                    <input v-model="password" class="input" type="password" @keyup.enter="login('password')">
                </div>
                <div style="display: inline-block;text-align: center;width: 100%;padding-left: 50px;">
                    <div @click="login('password')" class="login_btn" :class="{ loading }">登录
                    </div>
                    <div @click="handleForgotPassword" style="display: inline-block;margin-left: 20px;margin-top: 13px;cursor: pointer;">忘记密码</div>
                </div>
            </div>
            <div v-if="loginType == 'bio'">
                <div style="min-height: 60px;">
                    <!-- <img :src="avatar" width="128" style="border-radius: 15px;"> -->
                    <i class="avatar avatar_login"></i>
                </div>
                <div style="display: inline-block;text-align: center;width: 100%;margin-top: 13px;">
                    <div @click="login('bio')" class="login_btn" :class="{ loading }">登录</div>
                </div>
            </div>
            <div style="position: absolute;bottom: 20px;right: 30px;display: flex;align-items: center;gap: 20px;">
                <span @click="loginType = 'domain'" v-if="loginType !== 'domain'" title="密码登录" class="login_type_switch">
                    <el-icon><Lock /></el-icon>
                </span>
                <span @click="switchToBio" v-if="loginType !== 'bio' && bioAvailable" title="指纹/面容登录" class="login_type_switch">
                    <el-icon><Fingerprint /></el-icon>
                </span>
            </div>
            <div v-if="errMsg" class="login_err">{{ errMsg }}</div>
        </div>
    </div>
</template>

<script setup>
import { ref, onMounted, watch, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { client } from '@passwordless-id/webauthn'
import { Lock } from '@element-plus/icons-vue'
import Fingerprint from '@/assets/icon/Fingerprint.vue'
import http from '@/js/httpProxy.js'
import auth from '@/js/auth.js'

const route = useRoute()
const router = useRouter()

const loginType = ref('domain')
const loginName = ref('')
const password = ref('')
const avatar = ref("")
const errMsg = ref("")
const loading = ref(false)
const bioAvailable = ref(false)

const bioLocalStorageKey = "nway_system_bio_credential_id"
// 显式退出登录后写入 sessionStorage 的标记：回登录页时只展示 bio 界面、不自动唤起识别框
const bioSkipAutoLoginKey = "nway_system_bio_skip_auto_login"

onMounted(async () => {
    avatar.value = auth.getAvatar()
    const credentialId = window.localStorage.getItem(bioLocalStorageKey)
    let platformAvailable = false
    try {
        // 仅检测平台认证器（Windows Hello / Touch ID / Face ID 等），避免无指纹设备的浏览器误显示生物识别入口
        platformAvailable = await client.isLocalAuthenticator()
    } catch (e) {
        platformAvailable = false
    }
    bioAvailable.value = platformAvailable
    if (credentialId && platformAvailable) {
        loginType.value = 'bio'
        if (sessionStorage.getItem(bioSkipAutoLoginKey)) {
            // 显式退出登录后的首次进入：不自动唤起，避免"退出即重新登录"
            sessionStorage.removeItem(bioSkipAutoLoginKey)
        } else {
            login('bio')
        }
    } else {
        loginType.value = 'domain'
        nextTick(() => {
            document.getElementById("loginName")?.focus()
        })
    }
})

watch(() => loginType.value, (newVal) => {
    if (newVal === 'domain') {
        nextTick(() => {
            document.getElementById("loginName")?.focus()
        })
    }
})

/** 密码界面点击指纹图标切换到生物识别时立即唤起系统验证框 */
function switchToBio() {
    if (loading.value) return
    loginType.value = 'bio'
    login('bio')
}

async function login(type) {
    if (loading.value) return
    loading.value = true
    errMsg.value = ''
    try {
        if ("password" === type) {
            await loginPwd()
        } else if ("bio" === type) {
            await loginBio()
        }
    } catch (e) {
        handleClientError(e)
    } finally {
        loading.value = false
    }
}

function handleClientError(e) {
    if (e?.code && PASSWORD_CHANGE_CODES.includes(e.code)) {
        promptExpiredPassword()
        return
    }
    if (e?.message === '无法获取用户信息') {
        // 服务端已不存在该凭证（如升级后需重新注册），清理失效的本地提示
        window.localStorage.removeItem(bioLocalStorageKey)
        errMsg.value = '本机指纹/面容凭证已失效，请使用密码登录后重新注册'
        return
    }
    // 用户取消系统验证框时静默返回，不提示错误
    if (e?.name === 'NotAllowedError' || e?.name === 'AbortError') {
        return
    }
    errMsg.value = e?.response?.data?.msg || e?.message || '登录失败'
}

function handleForgotPassword() {
    ElMessage.info('请联系管理员重置密码')
}

async function loginPwd() {
    const { data } = await http.post("/login", {
        name: loginName.value,
        key: password.value,
        clientType: "pc",
        loginType: "password"
    })
    if (data.code === 200) {
        afterLogin(data.data)
    } else {
        handleLoginError(data)
    }
}

/** 密码过期 / 首次登录需改密：直接引导自助改密，避免用户卡在登录页 */
const PASSWORD_CHANGE_CODES = [1013, 1014]

function handleLoginError(data) {
    if (PASSWORD_CHANGE_CODES.includes(data.code)) {
        promptExpiredPassword()
        return
    }
    errMsg.value = data.msg
}

function promptExpiredPassword() {
    ElMessageBox.prompt('密码已过期或需先修改初始密码，请设置新密码（至少 8 位，需含大写字母、小写字母和数字）',
        '修改密码', {
        confirmButtonText: '确定修改',
        cancelButtonText: '取消',
        inputType: 'password',
        inputValidator: (value) => {
            if (!value || value.length < 8) return '密码长度不能少于 8 位'
            if (!/[A-Z]/.test(value)) return '密码必须包含大写字母'
            if (!/[a-z]/.test(value)) return '密码必须包含小写字母'
            if (!/\d/.test(value)) return '密码必须包含数字'
            return true
        }
    }).then(({ value }) => {
        http.post('/login/external/changePassword', {
            username: loginName.value,
            oldPassword: password.value,
            newPassword: value
        }).then(({ data }) => {
            if (data.code === 200) {
                password.value = ''
                errMsg.value = ''
                ElMessage.success('密码修改成功，请使用新密码登录')
            } else {
                errMsg.value = data.msg || '密码修改失败'
            }
        }).catch((error) => {
            errMsg.value = error.message || '密码修改失败'
        })
    }).catch(() => {
        errMsg.value = '请完成密码修改后再登录'
    })
}

async function loginBio() {
    if (!client.isAvailable()) {
        errMsg.value = '当前浏览器不支持生物识别'
        return
    }
    const credential = window.localStorage.getItem(bioLocalStorageKey)
    // 兼容旧版直接存储的裸 credentialId（非 JSON），统一按 { id, transports } 处理
    let allowCredential = null
    if (credential) {
        try {
            allowCredential = JSON.parse(credential)
        } catch (e) {
            allowCredential = { id: credential, transports: [] }
        }
    }
    const allowCredentials = allowCredential ? [allowCredential] : []

    // challenge 必须由服务端签发并一次性校验
    const challengeResp = await http.post('/login/bio/challenge', {
        clientType: 'pc',
        credentialId: allowCredential?.id
    })
    const { challenge, challengeId, rpId } = challengeResp.data.data

    let authentication
    try {
        authentication = await client.authenticate({
            challenge,
            domain: rpId || undefined,
            allowCredentials,
            userVerification: 'required',
            hints: ['client-device']
        })
    } catch (e) {
        // 用户取消（NotAllowedError / AbortError）时静默返回，不提示错误
        if (e?.name !== 'NotAllowedError' && e?.name !== 'AbortError') {
            errMsg.value = '生物识别验证失败，请重试'
        }
        return
    }

    const response = await http.post('/login', {
        key: authentication.id,
        clientType: 'pc',
        loginType: 'bio',
        challengeId,
        bioAssertion: {
            id: authentication.id,
            rawId: authentication.rawId,
            clientDataJSON: authentication.response.clientDataJSON,
            authenticatorData: authentication.response.authenticatorData,
            signature: authentication.response.signature,
            userHandle: authentication.response.userHandle
        }
    })
    const data = response.data
    if (data.code === 200) {
        if (authentication.id) {
            const transports = allowCredential?.id === authentication.id
                ? (allowCredential.transports || [])
                : []
            window.localStorage.setItem(bioLocalStorageKey, JSON.stringify({ id: authentication.id, transports }))
        }
        afterLogin(data.data)
    } else {
        handleLoginError(data)
    }
}

/**
 * 解析登录后的回跳地址（旧书签 / login-web 跳转壳会携带 redirect）。
 * 仅允许同源或公司内可信域名，避免开放重定向。
 */
function resolveRedirect() {
    const redirect = route.query.redirect
    if (!redirect || typeof redirect !== 'string') return ''
    try {
        const target = new URL(redirect, window.location.origin)
        const trusted = ['nway.net.cn', 'nway.com', 'nway.cn']
        const sameOrigin = target.origin === window.location.origin
        const trustedHost = trusted.some(h => target.hostname === h || target.hostname.endsWith('.' + h))
        const devLocal = import.meta.env.DEV && /^(localhost|127\.0\.0\.1)$/.test(target.hostname)
        return sameOrigin || trustedHost || devLocal ? target.href : ''
    } catch (e) {
        return ''
    }
}

/**
 * 登录成功后的统一处理：保存登录态；若服务端标记需先改密，则强制引导修改初始密码。
 */
function afterLogin(loginUser) {
    auth.saveUser(loginUser)
    auth.saveToken(loginUser.token)
    if (loginUser.pwdResetRequired) {
        promptChangeInitialPassword()
        return
    }
    const redirect = resolveRedirect()
    if (redirect) {
        const target = new URL(redirect)
        // 跨域子应用无法读取本域 sessionStorage：一次性通过 URL 传递 token，
        // 子应用读取后会立即从地址栏移除（见 app-web utils/hostAuth.js）
        if (target.origin !== window.location.origin) {
            target.searchParams.set('ds_token', loginUser.token)
        }
        window.location.replace(target.href)
        return
    }
    router.push("/")
}

/**
 * 强制修改初始密码（新建用户/管理员重置密码后首次登录）。
 * 改密成功后服务端会作废当前 Token，需用新密码重新登录。
 */
function promptChangeInitialPassword() {
    ElMessageBox.prompt('为保证账号安全，请先设置新密码（至少 8 位，需含大写字母、小写字母和数字）',
        '请修改初始密码', {
        confirmButtonText: '确定修改',
        showCancelButton: false,
        closeOnClickModal: false,
        closeOnPressEscape: false,
        showClose: false,
        inputType: 'password',
        inputValidator: (value) => {
            if (!value || value.length < 8) return '密码长度不能少于 8 位'
            if (!/[A-Z]/.test(value)) return '密码必须包含大写字母'
            if (!/[a-z]/.test(value)) return '密码必须包含小写字母'
            if (!/\d/.test(value)) return '密码必须包含数字'
            return true
        }
    }).then(({ value }) => {
        http.post("/login/resetPassword", null, { params: { password: value } }).then(({ data }) => {
            if (data.code === 200) {
                auth.clearUser()
                errMsg.value = ''
                ElMessage.success('密码修改成功，请使用新密码重新登录')
            } else {
                errMsg.value = data.msg || '密码修改失败'
            }
        }).catch((error) => {
            errMsg.value = error.message || '密码修改失败'
        })
    }).catch(() => {
        // 用户中断改密：保留登录态，但后端会持续拒绝业务接口，直至完成改密
        errMsg.value = '请完成初始密码修改后再使用系统'
    })
}
</script>

<style>
.login_area {
    border: 1px solid;
    display: flex;
    -webkit-box-align: center;
    align-items: center;
    -webkit-box-pack: center;
    justify-content: center;
    -webkit-box-orient: vertical;
    -webkit-box-direction: normal;
    flex-direction: column;
    position: absolute;
    top: 50%;
    left: 50%;
    width: 360px;
    height: 310px;
    margin-top: -185px;
    margin-left: -175px;
    background: hsla(0, 0%, 100%, .75);
    -webkit-box-shadow: 0 3px 9px 0 hsla(0, 0%, 63.1%, .5);
    box-shadow: 0 3px 9px 0 hsla(0, 0%, 63.1%, .5);
    border-radius: 14px;
    -webkit-transition: background 1.5s ease 0s;
    transition: background 1.5s ease 0s
}

.input {
    font-size: 22px;
    width: 180px;
    height: 46px;
    line-height: 46px;
    border: 1px solid;
    border-radius: 8px;
    margin-bottom: 10px;
    outline: 0;
    padding: 0 15px 0px 50px;
}

.icon_login {
    position: relative;
    left: 37px;
    top: 9px;
}

.avatar_login {
    border-radius: 10px !important;
    width: 128px !important;
    height: 120px !important;
    background-size: 128px !important;
}

.login_btn {
    position: relative;
    display: inline-block;
    cursor: pointer;
    font-size: 26px;
}

.login_type_switch {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    cursor: pointer;
}

.login_err {
    position: absolute;
    left: 0;
    right: 0;
    bottom: 40px;
    padding: 0 16px;
    text-align: center;
    font-size: 12px;
    line-height: 1.4;
    color: #f56c6c;
}

.login_btn.loading {
    cursor: wait;
    opacity: .6;
    pointer-events: none;
}

.login_btn.loading::before {
    content: "";
    position: absolute;
    right: -12px;
    top: -2px;
    width: 8px;
    height: 8px;
    border: 2px solid currentColor;
    border-top-color: transparent;
    border-radius: 50%;
    animation: login_spin .8s linear infinite;
}

@keyframes login_spin {
    to {
        transform: rotate(360deg);
    }
}
</style>