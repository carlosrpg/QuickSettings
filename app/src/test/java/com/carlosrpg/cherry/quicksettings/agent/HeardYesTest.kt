package com.carlosrpg.cherry.quicksettings.agent

import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test

class HeardYesTest {
    private val yes = "sim,pode,claro,lê,leia,ok,yes,read it".split(',')
    private val no = "não,nao,agora não,depois,no".split(',')

    @Test fun aYesInAnyWordingIsAYes() {
        listOf("Sim", "pode ler", "Claro!", "le pra mim", "OK", "yes please", "please read it").forEach { assertWithMessage(it).that(heardYes(it, yes, no)).isTrue() }
    }

    @Test fun aNoSilenceOrDoubtIsANo() {
        listOf("Não", "nao, depois", "agora não", "sim... não", "simples", "what?", "").forEach { assertWithMessage(it).that(heardYes(it, yes, no)).isFalse() }
    }
}
