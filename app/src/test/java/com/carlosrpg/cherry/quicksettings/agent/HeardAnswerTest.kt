package com.carlosrpg.cherry.quicksettings.agent

import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test

class HeardAnswerTest {
    private val yes = "sim,pode,claro,lê,leia,ok,yes,read it".split(',')
    private val no = "não,nao,agora não,depois,no".split(',')

    @Test fun aYesInAnyWordingIsAYes() {
        listOf("Sim", "pode ler", "Claro!", "le pra mim", "OK", "yes please", "please read it").forEach { assertWithMessage(it).that(heardAnswer(it, yes, no)).isTrue() }
    }

    @Test fun aNoWinsOverAYes() {
        listOf("Não", "nao, depois", "agora não", "sim... não").forEach { assertWithMessage(it).that(heardAnswer(it, yes, no)).isFalse() }
    }

    @Test fun anythingElseIsNoAnswer() {
        listOf("simples", "assim", "what?", "").forEach { assertWithMessage(it).that(heardAnswer(it, yes, no)).isNull() }
    }
}
