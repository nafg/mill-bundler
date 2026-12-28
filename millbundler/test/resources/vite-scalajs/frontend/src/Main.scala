import scala.scalajs.js
import scala.scalajs.js.annotation.JSImport

@js.native @JSImport("ms", JSImport.Default)
object ms extends js.Object {
  def apply(millis: Int): String = js.native
}

@main def run(): Unit = println(ms(60000))
