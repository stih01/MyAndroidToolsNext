package myandroidtools.next.core.ui.navigation

import android.content.Context
import android.content.res.XmlResourceParser
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.View
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.toDrawable
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException

/**
 * Собственная мини-модель меню выдвижной панели.
 *
 * Заменяет внутренние (непубличные) классы androidx.appcompat — MenuBuilder,
 * MenuItemImpl, SubMenuBuilder, MenuPresenter, SupportMenuInflater, — использование
 * которых запрещено правилами библиотеки (lint RestrictedApi) и могло сломаться
 * при обновлениях appcompat.
 *
 * Поддерживается ровно то подмножество формата menu-XML, которое нужно приложению:
 * корневой <menu>; <item> верхнего уровня с вложенным <menu> — это подзаголовок
 * секции; внутри — <group checkableBehavior="single"> с пунктами. Атрибуты пунктов:
 * id, title, icon, checkable, checked, visible. Разделители ставятся между секциями
 * и между группами с разными id (как в прежней реализации). Поведение «один
 * отмеченный пункт на всё меню» соответствует историческому.
 */
object DrawerMenu {

    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    /** Данные одного выбираемого пункта меню. */
    class MenuItem(
        val itemId: Int,
        val groupId: Int,
        val title: CharSequence?,
        var icon: Drawable?,
        val checkable: Boolean,
        var isChecked: Boolean
    )

    /** Плоский список элементов для адаптера RecyclerView. */
    sealed class Entry {
        /** Контейнер заголовка (design_grid_navigation_item_header), всегда позиция 0. */
        object Header : Entry()

        /** Подзаголовок секции (title top-level item, содержащего подменю). */
        class Subheader(val title: CharSequence?) : Entry()

        /** Разделитель между секциями и группами. */
        class Separator(val paddingTop: Int, val paddingBottom: Int) : Entry()

        /** Обычный выбираемый пункт. */
        class Item(val item: MenuItem) : Entry()
    }

    /** Секция разбора: подзаголовок + пункты/разделители внутри неё. */
    private class Section(val subheaderTitle: CharSequence?) {
        val entries = ArrayList<Entry>()
        var hasIcon = false
    }

    /**
     * Разбирает menu-ресурс в плоский список [Entry] для адаптера.
     * Первым элементом всегда идёт [Entry.Header].
     */
    fun parse(context: Context, menuRes: Int): List<Entry> {
        val parser = context.resources.getLayout(menuRes)
        val sections = ArrayList<Section>()
        try {
            // Доходим до корневого тега <menu>
            while (parser.next() != XmlPullParser.START_TAG) {
                // пропуск пролога и комментариев
            }
            if (parser.name != "menu") {
                throw XmlPullParserException(
                    "Ожидался корневой тег <menu>, найден <${parser.name}>"
                )
            }
            parseMenuLevel(context, parser, sections)
        } catch (e: XmlPullParserException) {
            throw IllegalArgumentException("Не удалось разобрать menu-ресурс #$menuRes", e)
        } catch (e: IOException) {
            throw IllegalArgumentException("Не удалось прочитать menu-ресурс #$menuRes", e)
        }

        // Сведение секций в плоский список
        val result = ArrayList<Entry>(sections.size * 4 + 1)
        result.add(Entry.Header)
        var sectionCount = 0
        for (section in sections) {
            if (sectionCount > 0) {
                result.add(Entry.Separator(0, 0))
            }
            if (section.subheaderTitle != null) {
                result.add(Entry.Subheader(section.subheaderTitle))
            }
            // Если в секции есть хоть один значок — добавляем прозрачные значки
            // пунктам без значка, чтобы текст всех пунктов выравнивался одинаково
            if (section.hasIcon) {
                for (entry in section.entries) {
                    val itemEntry = entry as? Entry.Item ?: continue
                    if (itemEntry.item.icon == null) {
                        itemEntry.item.icon = Color.TRANSPARENT.toDrawable()
                    }
                }
            }
            result.addAll(section.entries)
            sectionCount++
        }
        return result
    }

    /** Разбирает детей корневого <menu>: элементы верхнего уровня. */
    private fun parseMenuLevel(
        context: Context,
        parser: XmlResourceParser,
        sections: ArrayList<Section>
    ) {
        while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "item" -> parseItem(context, parser, sections)
                    "group" -> {
                        // Группы вне подзаголовков приложением не используются;
                        // на всякий случай разбираем в отдельную секцию без заголовка
                        val section = Section(null)
                        parseGroupInto(context, parser, section)
                        sections.add(section)
                    }
                }

                XmlPullParser.END_TAG -> if (parser.name == "menu") return
                XmlPullParser.END_DOCUMENT -> return
            }
        }
    }

    /**
     * Разбирает <item>. Parser стоит на его START_TAG.
     * item с вложенным <menu> — секция-подзаголовок; без — плоский пункт.
     */
    private fun parseItem(
        context: Context,
        parser: XmlResourceParser,
        sections: ArrayList<Section>
    ) {
        val id = parser.getAttributeResourceValue(ANDROID_NS, "id", View.NO_ID)
        val title = readTitle(context, parser)
        val icon = readIcon(context, parser)
        val checkable = parser.getAttributeBooleanValue(ANDROID_NS, "checkable", false)
        val checked = parser.getAttributeBooleanValue(ANDROID_NS, "checked", false)
        val visible = parser.getAttributeBooleanValue(ANDROID_NS, "visible", true)

        // Ищем вложенное <menu> среди детей item'а (до его закрывающего тега)
        var submenuStarted = false
        var depth = 0
        loop@ while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    if (depth == 0 && parser.name == "menu") {
                        submenuStarted = true
                        break@loop
                    }
                    depth++
                }

                XmlPullParser.END_TAG -> {
                    if (depth == 0) break@loop
                    depth--
                }

                XmlPullParser.END_DOCUMENT ->
                    throw XmlPullParserException("Неожиданный конец документа внутри <item>")
            }
        }

        if (!visible) {
            if (submenuStarted) skipSubtree(parser)
            return
        }

        if (submenuStarted) {
            // Секция-подзаголовок: заголовок + пункты вложенного меню
            val section = Section(title)
            parseSubMenu(context, parser, section)
            sections.add(section)
        } else {
            // Плоский пункт верхнего уровня (в текущем меню не используется)
            val section = Section(null)
            section.hasIcon = icon != null
            section.entries.add(Entry.Item(MenuItem(id, 0, title, icon, checkable, checked)))
            sections.add(section)
        }
    }

    /**
     * Разбирает содержимое вложенного <menu> (parser стоит на его START_TAG):
     * группы и отдельные пункты. Разделитель ставится между группами
     * с разными id (кроме первого пункта секции).
     */
    private fun parseSubMenu(context: Context, parser: XmlResourceParser, section: Section) {
        var lastGroupId = Int.MIN_VALUE
        var itemCount = 0
        while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "group" -> {
                        val gid = parser.getAttributeResourceValue(ANDROID_NS, "id", 0)
                        val behavior = parser.getAttributeValue(ANDROID_NS, "checkableBehavior")
                        val checkable = behavior != null && behavior != "none"
                        if (itemCount > 0 && gid != lastGroupId) {
                            section.entries.add(Entry.Separator(0, 0))
                        }
                        itemCount += parseGroupInto(context, parser, section, gid, checkable)
                        if (itemCount > 0) {
                            lastGroupId = gid
                        }
                    }

                    "item" -> {
                        val item =
                            readMenuItem(context, parser, groupId = 0, groupCheckable = false)
                        if (item != null) {
                            if (itemCount > 0 && item.groupId != lastGroupId) {
                                section.entries.add(Entry.Separator(0, 0))
                            }
                            if (item.icon != null) section.hasIcon = true
                            section.entries.add(Entry.Item(item))
                            itemCount++
                            lastGroupId = item.groupId
                        }
                    }
                }

                XmlPullParser.END_TAG -> if (parser.name == "menu") return
                XmlPullParser.END_DOCUMENT -> return
            }
        }
    }

    /**
     * Разбирает <group> (parser стоит на его START_TAG) в секцию.
     * @return количество добавленных пунктов
     */
    private fun parseGroupInto(
        context: Context,
        parser: XmlResourceParser,
        section: Section,
        groupId: Int = 0,
        groupCheckable: Boolean = false
    ): Int {
        var count = 0
        while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> if (parser.name == "item") {
                    val item = readMenuItem(context, parser, groupId, groupCheckable)
                    if (item != null) {
                        if (item.icon != null) section.hasIcon = true
                        section.entries.add(Entry.Item(item))
                        count++
                    }
                }

                XmlPullParser.END_TAG -> if (parser.name == "group") return count
                XmlPullParser.END_DOCUMENT -> return count
            }
        }
    }

    /** Читает атрибуты <item> и поглощает его до закрывающего тега. */
    private fun readMenuItem(
        context: Context,
        parser: XmlResourceParser,
        groupId: Int,
        groupCheckable: Boolean
    ): MenuItem? {
        val id = parser.getAttributeResourceValue(ANDROID_NS, "id", View.NO_ID)
        val title = readTitle(context, parser)
        val icon = readIcon(context, parser)
        val checkable = parser.getAttributeBooleanValue(ANDROID_NS, "checkable", groupCheckable)
        val checked = parser.getAttributeBooleanValue(ANDROID_NS, "checked", false)
        val visible = parser.getAttributeBooleanValue(ANDROID_NS, "visible", true)

        // Содержимое item (вложенные теги) не поддерживается
        while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG ->
                    throw XmlPullParserException(
                        "Вложенные теги внутри <item> не поддерживаются: <${parser.name}>"
                    )

                XmlPullParser.END_TAG -> return if (visible) {
                    MenuItem(id, groupId, title, icon, checkable, checked)
                } else {
                    null
                }

                XmlPullParser.END_DOCUMENT ->
                    throw XmlPullParserException("Неожиданный конец документа внутри <item>")
            }
        }
    }

    private fun readTitle(context: Context, parser: XmlResourceParser): CharSequence? {
        val res = parser.getAttributeResourceValue(ANDROID_NS, "title", 0)
        return if (res != 0) {
            context.resources.getText(res)
        } else {
            parser.getAttributeValue(ANDROID_NS, "title")
        }
    }

    private fun readIcon(context: Context, parser: XmlResourceParser): Drawable? {
        val res = parser.getAttributeResourceValue(ANDROID_NS, "icon", 0)
        return if (res != 0) AppCompatResources.getDrawable(context, res) else null
    }

    /** Поглощает поддерево целиком (от текущей позиции до закрывающего тега). */
    private fun skipSubtree(parser: XmlPullParser) {
        var depth = 0
        while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> if (depth == 0) return else depth--
                XmlPullParser.END_DOCUMENT -> return
            }
        }
    }
}

