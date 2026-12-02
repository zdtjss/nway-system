<template>
    <div class="page-loading">
        <div class="snail-wrap">
            <!-- x 起点取 -14：蜗牛本体中心(138)对齐画布中心(138)，爬行 ±60 保持左右对称 -->
            <svg class="snail-svg" viewBox="-14 0 304 94" role="presentation" focusable="false">
                <path class="trail" pathLength="100"
                    d="M30 83 q9 -6 18 0 t18 0 t18 0 t18 0 t18 0 t18 0 t18 0 t18 0 t18 0 t18 0 t18 0" />
                <g class="snail">
                    <!-- 以底部中点为锚点整体缩小蜗牛：路显得更长，也更像在慢慢赶路 -->
                    <g class="snail-scale" transform="translate(138 77) scale(0.65) translate(-106 -77)">
                        <g class="dash">
                            <g class="bob">
                                <path class="body"
                                    d="M46 70 C46 59 53 52 65 52 L108 52 C120 52 126 47 130 39 C133 30 140 24 149 24 C159 24 166 32 166 43 C166 53 162 63 154 68 C140 75 72 77 54 74 C49 73 46 72 46 70 Z" />
                                <g class="shell">
                                    <circle class="shell-fill" cx="88" cy="32" r="24" />
                                    <path class="spiral" d="M88 32 a3 3 0 1 1 -6 0 a6 6 0 0 1 12 0 a9 9 0 0 1 -18 0 a12 12 0 0 1 24 0" />
                                    <ellipse class="gloss" cx="80" cy="20" rx="6" ry="4" transform="rotate(-32 80 20)" />
                                </g>
                                <g class="eyes">
                                    <g class="eye">
                                        <circle class="eye-white" cx="139" cy="18" r="8.5" />
                                        <g class="gaze">
                                            <circle class="pupil" cx="141.4" cy="18.8" r="3.2" />
                                            <circle class="sparkle" cx="142.6" cy="17.4" r="1.1" />
                                        </g>
                                    </g>
                                    <g class="eye">
                                        <circle class="eye-white" cx="154" cy="20" r="8.5" />
                                        <g class="gaze">
                                            <circle class="pupil" cx="156.4" cy="20.8" r="3.2" />
                                            <circle class="sparkle" cx="157.6" cy="19.4" r="1.1" />
                                        </g>
                                    </g>
                                </g>
                                <ellipse class="blush" cx="157" cy="51" rx="4.6" ry="2.7" transform="rotate(-8 157 51)" />
                                <path class="tongue" d="M149 41.4 C149.4 50 152 51.6 153.6 51.2 C155.6 50.7 156.8 46 156.4 41.6 Z" />
                                <path class="mouth" d="M146 40 Q151.5 44.5 157 41" />
                            </g>
                            <!-- 冲刺时甩出的汗珠，显得很卖力 -->
                            <g class="sweat">
                                <path class="sweat-drop"
                                    d="M172 24 q-5 7 -5 10.5 a5 5 0 0 0 10 0 q0 -3.5 -5 -10.5 Z" />
                                <path class="sweat-drop"
                                    d="M183 32 q-3.3 4.6 -3.3 6.9 a3.3 3.3 0 0 0 6.6 0 q0 -2.3 -3.3 -6.9 Z" />
                            </g>
                        </g>
                    </g>
                </g>
            </svg>
        </div>
        <div class="loading-text">正在加载<span class="dots"><span class="dot"></span><span
                    class="dot"></span><span class="dot"></span></span></div>
    </div>
</template>

<style scoped>
.page-loading {
    /* 内容区本身为全屏（工具栏浮动覆盖），loading 需铺满整个视口，避免底部留白 */
    position: fixed;
    inset: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    background: linear-gradient(135deg, #f5f7fa 0%, #e8ecf1 100%);
    user-select: none;
}

.snail-wrap {
    width: 405px;
    max-width: 76vw;
}

.snail-svg {
    display: block;
    width: 100%;
    height: auto;
}

/* 蜗牛配色为插画固定色，不随主题变化 */
.body {
    fill: #fff3da;
    stroke: #4b3327;
    stroke-width: 3;
    stroke-linejoin: round;
}

.shell-fill {
    fill: #ffb37c;
    stroke: #4b3327;
    stroke-width: 3;
}

.spiral {
    fill: none;
    stroke: #e2763c;
    stroke-width: 3.2;
    stroke-linecap: round;
}

.gloss {
    fill: #fff;
    opacity: 0.45;
}

.eye-white {
    fill: #fff;
    stroke: #4b3327;
    stroke-width: 2.6;
}

.pupil {
    fill: #33261b;
}

.sparkle {
    fill: #fff;
}

.blush {
    fill: #f79289;
    opacity: 0.6;
}

.mouth {
    fill: none;
    stroke: #4b3327;
    stroke-width: 2.4;
    stroke-linecap: round;
}

/* 吐舌头：默认收起，冲刺结束后调皮地弹一下 */
.tongue {
    fill: #f87f8d;
    stroke: #4b3327;
    stroke-width: 2.2;
    stroke-linejoin: round;
    transform-box: view-box;
    transform-origin: 152px 41px;
    transform: scaleY(0);
}

.trail {
    fill: none;
    stroke: #9ad9ee;
    stroke-width: 6;
    stroke-linecap: round;
    opacity: 0.8;
}

/* 汗珠：只在冲刺阶段甩出，表现卖力 */
.sweat-drop {
    fill: #a9def0;
    stroke: #4b3327;
    stroke-width: 1.6;
    opacity: 0;
}

.loading-text {
    display: inline-flex;
    align-items: center;
    margin-top: 16px;
    font-size: 16px;
    font-weight: 500;
    color: #303133;
    letter-spacing: 2px;
}

.dots {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    margin-left: 4px;
}

.dot {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background-color: #e2763c;
}

/* 全程匀速：位移线性推进，只保留首尾淡入淡出，避免末尾突然加速 */
@keyframes crawl {
    0% {
        transform: translateX(-60px);
        opacity: 0;
    }
    12% {
        opacity: 1;
    }
    88% {
        opacity: 1;
    }
    100% {
        transform: translateX(60px);
        opacity: 0;
    }
}

/* 蓄力时轻轻后仰，冲刺时缓缓前倾，幅度收小避免抖动感 */
@keyframes dash-lean {
    0%, 38%, 100% {
        transform: rotate(0deg);
    }
    48% {
        transform: rotate(-1.4deg);
    }
    62% {
        transform: rotate(2.6deg);
    }
    76% {
        transform: rotate(0deg);
    }
}

@keyframes bob {
    0%, 100% {
        transform: translateY(0) rotate(0deg);
    }
    50% {
        transform: translateY(-4.5px) rotate(-1.2deg);
    }
}

@keyframes shell-sway {
    0%, 100% {
        transform: rotate(0deg);
    }
    35% {
        transform: rotate(3deg);
    }
    70% {
        transform: rotate(-2deg);
    }
}

@keyframes blink {
    0%, 88%, 100% {
        transform: scaleY(1);
    }
    91% {
        transform: scaleY(0.1);
    }
    94% {
        transform: scaleY(1);
    }
}

/* 路与蜗牛同速：从蜗牛头部前方起步，匀速延伸到路线终点 */
@keyframes trail-grow {
    0% {
        stroke-dashoffset: 55;
        opacity: 0;
    }
    12% {
        opacity: 0.8;
    }
    88% {
        opacity: 0.8;
    }
    100% {
        stroke-dashoffset: 0;
        opacity: 0;
    }
}

/* 眼珠四处乱瞟，冲出去前还回头瞄一眼，冲刺时盯紧前方 */
@keyframes gaze {
    0%, 22%, 30% {
        transform: translate(0, 0);
    }
    34%, 38% {
        transform: translate(-2.4px, 1px);
    }
    46%, 62% {
        transform: translate(1.6px, -1.2px);
    }
    72%, 100% {
        transform: translate(0, 0);
    }
}

/* 舌头一伸一收，放在冲刺结束之后 */
@keyframes blep {
    0%, 66%, 84%, 100% {
        transform: scaleY(0);
    }
    72%, 78% {
        transform: scaleY(1);
    }
}

/* 汗珠被甩出去：一个周期内分两次短促甩出，显得一路都很卖力 */
@keyframes sweat-fly {
    0%, 26%, 62%, 100% {
        opacity: 0;
        transform: translate(0, 0);
    }
    32% {
        opacity: 1;
        transform: translate(1px, -3px);
    }
    38% {
        opacity: 0.9;
        transform: translate(4px, -10px);
    }
    44% {
        opacity: 0;
        transform: translate(7px, -16px);
    }
    68% {
        opacity: 1;
        transform: translate(1px, -3px);
    }
    74% {
        opacity: 0.9;
        transform: translate(4px, -10px);
    }
    80% {
        opacity: 0;
        transform: translate(7px, -16px);
    }
}

@keyframes hop {
    0%, 55%, 100% {
        transform: translateY(0) scale(1);
        opacity: 0.45;
    }
    25% {
        transform: translateY(-5px) scale(1.1);
        opacity: 1;
    }
}

/* 全部动效只用 transform / opacity / stroke-dashoffset，避免加载期间触发重排 */
@media (prefers-reduced-motion: no-preference) {
    .snail {
        animation: crawl 8.8s linear infinite;
    }

    .dash {
        transform-box: fill-box;
        transform-origin: center bottom;
        animation: dash-lean 8.8s ease-in-out infinite;
    }

    .bob {
        transform-box: fill-box;
        transform-origin: center;
        animation: bob 1.8s ease-in-out infinite;
    }

    .shell {
        transform-box: view-box;
        transform-origin: 88px 32px;
        animation: shell-sway 2.8s ease-in-out infinite;
    }

    .eye {
        transform-box: fill-box;
        transform-origin: center;
        animation: blink 3.8s ease-in-out infinite;
    }

    /* 两只眼睛错开眨眼，显得有点鬼机灵 */
    .eye:nth-child(2) {
        animation-delay: 0.16s;
    }

    .gaze {
        animation: gaze 8.8s ease-in-out infinite;
    }

    .tongue {
        animation: blep 8.8s ease-in-out infinite;
    }

    .sweat-drop {
        animation: sweat-fly 8.8s ease-in-out infinite;
    }

    .sweat-drop:nth-child(2) {
        animation-delay: 0.2s;
    }

    .trail {
        stroke-dasharray: 100;
        stroke-dashoffset: 100;
        animation: trail-grow 8.8s linear infinite;
    }

    .dot {
        animation: hop 1.4s ease-in-out infinite;
    }

    .dot:nth-child(2) {
        animation-delay: 0.18s;
    }

    .dot:nth-child(3) {
        animation-delay: 0.36s;
    }
}
</style>
