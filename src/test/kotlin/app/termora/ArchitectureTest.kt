package app.termora

import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import com.tngtech.archunit.library.freeze.FreezingArchRule

/**
 * 架构检查 —— 与 architecture-policy.yaml 互为镜像，拓扑变更时同一次提交内一起改。
 *
 * 存量违规冻结在 archunit-violations/（FreezingArchRule 违规库，随仓库提交）：
 * 基线内的违规不失败，新增违规一律失败。刷新基线是人工评审动作，
 * 在独立提交中开启 freeze.refreeze 重新生成；CI 永不自动刷新。
 *
 * 覆盖范围：主源码（src/main）。plugins/ 下各插件是独立 Gradle 子项目，不在本测试
 * 的类路径上，其依赖方向由"根项目不依赖插件子项目"这一构建事实保证。
 */
@AnalyzeClasses(
    packages = ["app.termora"],
    importOptions = [ImportOption.DoNotIncludeTests::class]
)
class ArchitectureTest {

    // 规则 1（分层方向）：终端引擎不得依赖展示层。
    // 引擎 = app.termora.terminal 精确包；展示层 = panel/ 子包与 Swing。
    // UI（panel）经引擎公共接口使用引擎，方向不可反转。
    @ArchTest
    val terminalEngineMustNotDependOnPresentation: ArchRule = FreezingArchRule.freeze(
        noClasses()
            .that().resideInAPackage("app.termora.terminal")
            .should().dependOnClassesThat()
            .resideInAnyPackage("app.termora.terminal.panel..", "javax.swing..")
    )

    // 规则 2（禁循环）：持久层是本仓库所有包级循环的枢纽 —— 全部特性包都依赖
    // DatabaseManager，因此 database 一旦反向依赖任何特性包，即构成 package 级循环。
    // 规则按"database 不得依赖特性包"的方向强制，打破经 database 的所有循环。
    //
    // 为什么不是 slices().should().beFreeOfCycles()：循环违规是多行消息，与
    // 冻结基线的逐行存储无法可靠匹配（实测两次运行被判 100 条新增、基线被清空），
    // 冻结循环检查是已知不稳定模式（参照 checkstyle/checkstyle#14053 的结论）。
    // 单行依赖消息的规则可稳定冻结，故用枢纽方向等价表达。
    @ArchTest
    val databaseMustNotDependOnFeatureSlices: ArchRule = FreezingArchRule.freeze(
        noClasses()
            .that().resideInAPackage("app.termora.database..")
            .should().dependOnClassesThat()
            .resideInAnyPackage(
                "app.termora.account..",
                "app.termora.addons..",
                "app.termora.findeverywhere..",
                "app.termora.highlight..",
                "app.termora.keymap..",
                "app.termora.keymgr..",
                "app.termora.macro..",
                "app.termora.plugin..",
                "app.termora.protocol..",
                "app.termora.snippet..",
                "app.termora.tag..",
                "app.termora.terminal..",
                "app.termora.transfer..",
                "app.termora.tree..",
                "app.termora.tlog..",
                "app.termora.x11..",
                "app.termora.keyboardinteractive..",
            )
    )

    // 规则 3（真实痛点边界）：内置插件的内部实现不得被外界深探。
    // plugin/internal/<name> 是内置插件的实现包，其实现类（SSHTerminalTab、
    // SshClients 等）事实上已被当作公共 API 使用：仅 internal.ssh 就被主源
    // 21 个文件引用（TermoraFrame、NewHostTree、transfer、keymgr、panel/vw、
    // protocol……），重构内部实现会波及一大片。外界应经 Plugin/Extension
    // 扩展点接入。跨内置插件的组合（如 sftppty 基于 ssh）不受本规则限制；
    // internal 根包下的共享选项面板（Basic*Option、AltKeyModifier）保持可用。
    // 注意：plugins/* 独立子模块不在本测试类路径上，管不到（见类注释）。
    @ArchTest
    val builtinPluginInternalsMustNotBeReachedInto: ArchRule = FreezingArchRule.freeze(
        noClasses()
            .that().resideOutsideOfPackages(
                "app.termora.plugin.internal.ssh..",
                "app.termora.plugin.internal.sftppty..",
                "app.termora.plugin.internal.telnet..",
                "app.termora.plugin.internal.wsl..",
                "app.termora.plugin.internal.rdp..",
                "app.termora.plugin.internal.local..",
            )
            .should().dependOnClassesThat()
            .resideInAnyPackage(
                "app.termora.plugin.internal.ssh..",
                "app.termora.plugin.internal.sftppty..",
                "app.termora.plugin.internal.telnet..",
                "app.termora.plugin.internal.wsl..",
                "app.termora.plugin.internal.rdp..",
                "app.termora.plugin.internal.local..",
            )
    )
}
